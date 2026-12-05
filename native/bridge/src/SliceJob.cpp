#include "orca_engine/SliceJob.hpp"
#include "Thumbnails.hpp"
#include "orca_engine/Calibration.hpp"

#include <exception>
#include <filesystem>

#include "ConfigBuilder.hpp"
#include "SliceMessages.hpp"
#include "WipeTower.hpp"
#include "PresetCatalogImpl.hpp"
#include "orca_engine/Project.hpp"
#include "libslic3r/BoundingBox.hpp"
#include "libslic3r/Exception.hpp"
#include "libslic3r/LocalesUtils.hpp"
#include "libslic3r/GCode/GCodeProcessor.hpp"
#include "libslic3r/Model.hpp"
#include "libslic3r/Print.hpp"
#include "libslic3r/PrintBase.hpp"

namespace orca::engine {

// --- CancelToken ---------------------------------------------------------

void CancelToken::request_cancel()
{
    std::lock_guard<std::mutex> lock(m_mutex);
    m_requested = true;
    if (m_print != nullptr)
        m_print->cancel();
}

bool CancelToken::is_cancel_requested() const
{
    std::lock_guard<std::mutex> lock(m_mutex);
    return m_requested;
}

void CancelToken::attach(Slic3r::PrintBase* print)
{
    std::lock_guard<std::mutex> lock(m_mutex);
    m_print = print;
    if (m_requested)
        m_print->cancel();
}

void CancelToken::detach()
{
    std::lock_guard<std::mutex> lock(m_mutex);
    m_print = nullptr;
}

// Grants run_slice() access to CancelToken's attach/detach without making
// them part of the public API.
class SliceJobAccess {
public:
    // Attaches for the lifetime of the scope, so a cancel can never reach a
    // Print that has been destroyed.
    class ScopedAttach {
    public:
        ScopedAttach(CancelToken& token, Slic3r::PrintBase& print) : m_token(token) { m_token.attach(&print); }
        ~ScopedAttach() { m_token.detach(); }
        ScopedAttach(const ScopedAttach&) = delete;
        ScopedAttach& operator=(const ScopedAttach&) = delete;

    private:
        CancelToken& m_token;
    };
};

// --- run_slice -----------------------------------------------------------

namespace {

// Center of the bed's printable area, where the job's objects are placed.
Slic3r::Vec2d bed_center(const Slic3r::DynamicPrintConfig& config)
{
    const auto* area = config.opt<Slic3r::ConfigOptionPoints>("printable_area");
    if (area == nullptr || area->values.empty())
        return Slic3r::Vec2d::Zero();
    Slic3r::BoundingBoxf box;
    for (const Slic3r::Vec2d& point : area->values)
        box.merge(point);
    return box.center();
}

Slic3r::Model load_model(const std::string& path)
{
    using Slic3r::LoadStrategy;
    Slic3r::Model model = Slic3r::Model::read_from_file(
        path, nullptr, nullptr, LoadStrategy::AddDefaultInstances | LoadStrategy::LoadModel);
    if (model.objects.empty())
        throw std::runtime_error("The file contains no printable objects: " + path);
    for (Slic3r::ModelObject* object : model.objects)
        object->ensure_on_bed();
    return model;
}

SliceStatistics collect_statistics(const Slic3r::Print& print, const Slic3r::GCodeProcessorResult& result,
                                   const std::string& gcode_path)
{
    using Mode = Slic3r::PrintEstimatedStatistics::ETimeMode;
    SliceStatistics stats;
    stats.print_time_seconds = result.print_statistics.modes[static_cast<size_t>(Mode::Normal)].time;
    stats.filament_used_mm = print.print_statistics().total_used_filament;
    stats.filament_used_g = print.print_statistics().total_weight;
    for (const Slic3r::PrintObject* object : print.objects())
        stats.layer_count = std::max(stats.layer_count, object->layer_count());
    std::error_code ec;
    const auto size = std::filesystem::file_size(gcode_path, ec);
    stats.gcode_bytes = ec ? 0 : static_cast<std::size_t>(size);
    return stats;
}

} // namespace

namespace {

// The common pipeline: config, apply, validate, process, export.
// A calibration test's own G-code (Plater::_calib_pa_pattern_gen_gcode): each
// pressure advance pattern's lines, per layer, as the plate's custom G-code.
void add_calibration(Slic3r::Model& model, const Slic3r::DynamicPrintConfig& config, const ProjectCalibration& calibration)
{
    if (calibration.params.mode != Slic3r::CalibMode::Calib_PA_Pattern || model.objects.empty())
        return;
    // From the calibration's own parameters, which outlive the slice (the pattern keeps a reference).
    Slic3r::CalibPressureAdvancePattern pattern(calibration.params, config, calibration.is_bbl_machine, *model.objects.front(),
                                                Slic3r::Vec3d::Zero());
    std::vector<Slic3r::CustomGCode::Info> per_test;
    for (const Slic3r::ModelObject* object : model.objects)
        per_test.push_back(pattern.generate_custom_gcodes(config, calibration.is_bbl_machine, *object, Slic3r::Vec3d::Zero()));
    model.curr_plate_index = 0;
    Slic3r::CustomGCode::Info& plate = model.plates_custom_gcodes[0];
    plate = std::move(per_test.front());
    for (std::size_t layer = 0; layer < plate.gcodes.size(); ++layer)
        for (std::size_t test = 1; test < per_test.size(); ++test)
            if (layer < per_test[test].gcodes.size())
                plate.gcodes[layer].extra += per_test[test].gcodes[layer].extra;
}

SliceOutcome slice_model(Slic3r::Model& model, bool center_on_bed, const SliceRequest& request,
                         ProgressSink& progress, CancelToken& cancel, PresetCatalog* catalog,
                         const ProjectCalibration* calibration = nullptr)
{
    SliceOutcome outcome;
    // Outside the try: the errors name the objects through it.
    Slic3r::Print print;
    try {
        Slic3r::DynamicPrintConfig config =
            ConfigBuilder::resolve(request.presets, request.config_overrides, catalog);
        if (center_on_bed)
            model.center_instances_around_point(bed_center(config));

        print.set_status_callback([&progress](const Slic3r::PrintBase::SlicingStatus& status) {
            if (status.percent >= 0)
                progress.on_progress(status.percent, status.text);
        });
        SliceJobAccess::ScopedAttach attached(cancel, print);

        if (calibration != nullptr) {
            add_calibration(model, config, *calibration);
            print.set_calib_params(calibration->params);
        }
        print.apply(model, config);
        std::vector<Slic3r::StringObjectException> warnings;
        const Slic3r::StringObjectException error = print.validate(&warnings);
        if (!error.string.empty()) {
            detail::add_message(outcome.messages, detail::validation_message(error, SliceMessage::Level::Error));
            outcome.error = error.string;
            return outcome;
        }
        for (const Slic3r::StringObjectException& warning : warnings)
            detail::add_message(outcome.messages, detail::validation_message(warning, SliceMessage::Level::Warning));
        if (print.empty()) {
            outcome.error = "Nothing to slice: no object lies fully inside the print volume.";
            return outcome;
        }

        print.process();
        Slic3r::GCodeProcessorResult result;
        // Upstream creates the output's parent folder and expects it to exist or be
        // named; a bare file name has an empty parent, so resolve it first.
        const std::string gcode_path = std::filesystem::absolute(request.output_gcode_path).string();
        // The pictures the printer shows, as the desktop renders them for the profile's sizes and format.
        print.export_gcode(gcode_path, &result,
                           [&model, &config](const Slic3r::ThumbnailsParams& params) { return render_thumbnails(model, config, params); });
        detail::add_step_warnings(print, outcome.messages);
        detail::add_gcode_warnings(result, outcome.messages);

        outcome.status = SliceOutcome::Status::Succeeded;
        outcome.statistics = collect_statistics(print, result, gcode_path);
    } catch (const Slic3r::CanceledException&) {
        outcome.status = SliceOutcome::Status::Canceled;
    } catch (const Slic3r::SlicingErrors& e) {
        // Its own message is just "Errors"; the reasons are per object.
        outcome.status = SliceOutcome::Status::Failed;
        outcome.error = print.slicing_errors_message(e);
        if (outcome.error.empty())
            outcome.error = "Slicing failed";
        detail::add_slicing_errors(print, e, outcome.messages);
        detail::add_step_warnings(print, outcome.messages);
    } catch (const Slic3r::SlicingError& e) {
        outcome.status = SliceOutcome::Status::Failed;
        outcome.error = print.slicing_errors_message(Slic3r::SlicingErrors({e}));
        detail::add_slicing_errors(print, Slic3r::SlicingErrors({e}), outcome.messages);
        detail::add_step_warnings(print, outcome.messages);
    } catch (const std::exception& e) {
        outcome.status = SliceOutcome::Status::Failed;
        outcome.error = e.what();
    }
    return outcome;
}

} // namespace

SliceOutcome run_slice(const SliceRequest& request, ProgressSink& progress, CancelToken& cancel, PresetCatalog* catalog)
{
    try {
        Slic3r::Model model = load_model(request.model_path);
        return slice_model(model, true, request, progress, cancel, catalog);
    } catch (const std::exception& e) {
        SliceOutcome outcome;
        outcome.error = e.what();
        return outcome;
    }
}

SliceOutcome run_slice(const Project& project, const SliceRequest& request, ProgressSink& progress,
                       CancelToken& cancel, PresetCatalog* catalog)
{
    // Slice a copy of the current plate: the project stays editable while (and
    // after) it slices. The plate's own settings come over the request's.
    Slic3r::Model model = project.plate_model_copy();
    if (model.objects.empty()) {
        SliceOutcome outcome;
        outcome.error = "This plate is empty: put an object on it first.";
        return outcome;
    }
    SliceRequest plate_request = request;
    for (const auto& [key, value] : project.plate_settings())
        plate_request.config_overrides[key] = value;
    // The prime tower where the plate shows it: its saved spot, kept on the bed.
    try {
        const Slic3r::DynamicPrintConfig config =
            ConfigBuilder::resolve(plate_request.presets, plate_request.config_overrides, catalog);
        if (const auto tower = detail::place_wipe_tower(project, config)) {
            plate_request.config_overrides["wipe_tower_x"] = Slic3r::float_to_string_decimal_point(tower->x);
            plate_request.config_overrides["wipe_tower_y"] = Slic3r::float_to_string_decimal_point(tower->y);
        }
    } catch (const std::exception&) {
        // slice_model() reports a config that does not resolve.
    }
    const std::shared_ptr<const ProjectCalibration> calibration = project.calibration();
    return slice_model(model, false, plate_request, progress, cancel, catalog, calibration.get());
}

} // namespace orca::engine
