// Calibration tests: a port of desktop OrcaSlicer's Plater::calib_* setups
// (src/slic3r/GUI/Plater.cpp, with the helpers of src/slic3r/Utils/CalibUtils.cpp
// they use), without the GUI. Each builds the test project from the model in
// resources/calib, changes settings as the desktop changes its edited presets
// (returned as changes for the app to apply), and keeps the parameters the
// G-code generator reads. Belt printers' variants are left for later.

#include "orca_engine/Calibration.hpp"

#include <algorithm>
#include <clocale>
#include <cstdio>
#include <cstdlib>
#include <cmath>
#include <set>
#include <stdexcept>

#include "ConfigBuilder.hpp"
#include "libslic3r/Arrange.hpp"
#include "libslic3r/BoundingBox.hpp"
#include "libslic3r/Config.hpp"
#include "libslic3r/CutUtils.hpp"
#include "libslic3r/Flow.hpp"
#include "libslic3r/Geometry.hpp"
#include "libslic3r/Model.hpp"
#include "libslic3r/Preset.hpp"
#include "libslic3r/PrintConfig.hpp"
#include "libslic3r/TriangleMesh.hpp"
#include "libslic3r/Utils.hpp"
#include "orca_engine/Project.hpp"

namespace orca::engine {

using namespace Slic3r;

namespace {

// The presets' settings as one config, changed as the desktop changes its edited
// print, filament and printer presets. A filament setting changes only for the
// filament the test prints with, as the desktop edits only that filament's preset.
class Settings {
public:
    Settings(DynamicPrintConfig config, int filament) : config(std::move(config)), filament(std::max(filament, 0))
    {
        for (const std::string& key : Preset::filament_options())
            filament_keys.insert(key);
    }

    DynamicPrintConfig config;

    // set_key_value on an edited preset, as the option's own type (a nullable vector
    // for the per-nozzle settings, whatever the desktop's call site names).
    void set(const std::string& key, ConfigOption* value)
    {
        std::unique_ptr<ConfigOption> given(value);
        const ConfigOptionDef* def = config.def()->get(key);
        if (def == nullptr)
            return;
        std::unique_ptr<ConfigOption> owned(def->create_empty_option());
        owned->set(given.get());
        if (filament_keys.count(key) != 0 && owned->is_vector()) {
            auto* current = dynamic_cast<ConfigOptionVectorBase*>(config.option(key));
            if (current != nullptr && current->size() > 1) {
                if (std::size_t(filament) < current->size())
                    current->set_at(owned.get(), std::size_t(filament), 0);
                return;
            }
        }
        config.set_key_value(key, owned.release());
    }

    // set_config_values: every value of a vector option (the filament's, for a filament option).
    void set_all(const std::string& key, double value) { set_values<double>(key, value); }
    void set_all_ints(const std::string& key, int value) { set_values<int>(key, value); }
    void set_all_bools(const std::string& key, bool value) { set_values<unsigned char>(key, value ? 1 : 0); }

    // [key] set from one value as typed: a scalar as is, a vector's every value (the
    // filament's, for a filament setting). False when the text isn't a value of it.
    bool set_value(const std::string& key, const std::string& text)
    {
        const ConfigOptionDef* def = config.def()->get(key);
        ConfigOption* current = config.option(key);
        if (def == nullptr || current == nullptr)
            return false;
        // libslic3r's number parsing lets text that isn't one through.
        switch (def->type) {
        case coFloat: case coFloats: case coInt: case coInts: case coPercent: case coPercents:
        case coFloatOrPercent: case coFloatsOrPercents: {
            std::string number = text;
            if (!number.empty() && number.back() == '%')
                number.pop_back();
            char* end = nullptr;
            std::strtod(number.c_str(), &end);
            if (number.empty() || end != number.c_str() + number.size())
                return false;
            break;
        }
        default: break;
        }
        std::unique_ptr<ConfigOption> parsed(def->create_empty_option());
        if (!parsed->deserialize(text, false))
            return false;
        auto* vector = dynamic_cast<ConfigOptionVectorBase*>(current);
        if (vector == nullptr) {
            current->set(parsed.get());
            return true;
        }
        if (dynamic_cast<ConfigOptionVectorBase*>(parsed.get())->size() == 0)
            return false;
        const bool one = filament_keys.count(key) != 0 && vector->size() > 1;
        for (std::size_t i = 0; i < vector->size(); ++i)
            if (!one || i == std::size_t(filament))
                vector->set_at(parsed.get(), i, 0);
        return true;
    }

    // [key]'s value for the filament (a printer setting's first), serialized.
    std::optional<std::string> value_of(const std::string& key) const
    {
        const ConfigOption* option = config.option(key);
        if (option == nullptr)
            return std::nullopt;
        const auto* vector = dynamic_cast<const ConfigOptionVectorBase*>(option);
        if (vector == nullptr)
            return option->serialize();
        if (vector->size() == 0)
            return std::string();
        const std::size_t index = filament_keys.count(key) != 0 ? std::min(std::size_t(filament), vector->size() - 1) : 0;
        const std::vector<std::string> values = vector->vserialize();
        return index < values.size() ? values[index] : std::string();
    }

    // A float vector's [index] value, nullable or not; [fallback] when it has none.
    double float_at(const std::string& key, std::size_t index = 0, double fallback = 0.0) const
    {
        const auto* option = dynamic_cast<const ConfigOptionVector<double>*>(config.option(key));
        if (option == nullptr || option->values.empty())
            return fallback;
        return option->values[std::min(index, option->values.size() - 1)];
    }

    // Raises every value of a float vector to at least [value].
    void raise_all(const std::string& key, double value)
    {
        if (auto* option = dynamic_cast<ConfigOptionVector<double>*>(config.option(key)))
            for (double& v : option->values)
                v = std::max(v, value);
    }

    double nozzle_diameter(int extruder = 0) const { return float_at("nozzle_diameter", std::size_t(std::max(extruder, 0)), 0.4); }

    double filament_value(const std::string& key) const { return float_at(key, std::size_t(filament)); }

    // Plater's has_junction_deviation: Marlin 2 with a junction deviation set.
    bool has_junction_deviation() const
    {
        const auto* flavor = config.option<ConfigOptionEnum<GCodeFlavor>>("gcode_flavor");
        return flavor != nullptr && flavor->value == GCodeFlavor::gcfMarlinFirmware && float_at("machine_max_junction_deviation") > 0.0;
    }

    // Plater's zero_pressure_advance_where_disabled.
    void zero_pressure_advance_where_disabled()
    {
        auto* enable_pa = dynamic_cast<ConfigOptionVector<unsigned char>*>(config.option("enable_pressure_advance"));
        auto* pa = dynamic_cast<ConfigOptionVector<double>*>(config.option("pressure_advance"));
        auto* adaptive_pa = dynamic_cast<ConfigOptionVector<unsigned char>*>(config.option("adaptive_pressure_advance"));
        if (enable_pa == nullptr || pa == nullptr || adaptive_pa == nullptr || pa->empty() || adaptive_pa->empty())
            return;
        if (pa->size() < enable_pa->size())
            pa->resize(enable_pa->size());
        if (adaptive_pa->size() < enable_pa->size())
            adaptive_pa->resize(enable_pa->size());
        for (std::size_t i = 0; i < enable_pa->size(); ++i) {
            if (enable_pa->values[i])
                continue;
            enable_pa->values[i] = 1;
            pa->values[i] = 0.0;
            adaptive_pa->values[i] = 0;
        }
    }

    // CalibUtils' update_speed_parameter: [key] as fast as the filament's max volumetric speed allows.
    void update_speed_parameter(const std::string& key)
    {
        const float nozzle = float(nozzle_diameter());
        const float layer_height = float(config.opt_float("layer_height"));
        float line_width = float(config.get_abs_value("line_width", nozzle));
        if (line_width <= 0.f)
            line_width = Flow::auto_extrusion_width(frPerimeter, nozzle);
        const Flow flow(line_width, layer_height, nozzle);
        const double max_speed = filament_value("filament_max_volumetric_speed") / flow.mm3_per_mm();
        if (auto* speed = dynamic_cast<ConfigOptionVector<double>*>(config.option(key)); speed != nullptr && !speed->values.empty())
            speed->values[0] = max_speed;
    }

    // CalibUtils' generate_max_speed_parameter_value, for one extruder.
    std::vector<double> max_speed_parameter_value(const std::string& key, float line_width, float layer_height, bool linear, int pass) const
    {
        const Flow flow(line_width, layer_height, float(nozzle_diameter()));
        const double max_volumetric = filament_value("filament_max_volumetric_speed");
        const double flow_ratio = filament_value("filament_flow_ratio");
        const double max_speed = linear ? max_volumetric / (flow.mm3_per_mm() * (flow_ratio + (pass == 2 ? 0.035 : 0.05)) / flow_ratio)
                                        : max_volumetric / (flow.mm3_per_mm() * (pass == 1 ? 1.2 : 1));
        const double current = float_at(key, 0, max_speed);
        return {std::floor(std::min(current, max_speed))};
    }

    BoundingBoxf bed() const
    {
        const auto* area = config.option<ConfigOptionPoints>("printable_area");
        return area == nullptr ? BoundingBoxf(Vec2d(0, 0), Vec2d(220, 220)) : get_extents(area->values);
    }

private:
    template<class T> void set_values(const std::string& key, T value)
    {
        auto* option = dynamic_cast<ConfigOptionVector<T>*>(config.option(key));
        if (option == nullptr)
            return;
        if (filament_keys.count(key) != 0 && option->values.size() > 1) {
            if (std::size_t(filament) < option->values.size())
                option->values[std::size_t(filament)] = value;
            return;
        }
        for (auto& v : option->values)
            v = value;
    }

    int filament;
    std::set<std::string> filament_keys;
};

// The settings the test changed, as the app stores changes.
std::map<std::string, std::string> changes(const DynamicPrintConfig& before, const DynamicPrintConfig& after)
{
    std::map<std::string, std::string> out;
    for (const std::string& key : after.keys()) {
        const ConfigOption* now = after.option(key);
        const ConfigOption* was = before.option(key);
        if (now != nullptr && (was == nullptr || !(*now == *was)))
            out[key] = now->serialize();
    }
    return out;
}

// add_model: the test model from resources/calib, on the bed, its objects together in the middle.
Model load_test_model(const std::string& relative, const BoundingBoxf& bed)
{
    const std::string path = resources_dir() + relative;
    Model model = Model::read_from_file(path, nullptr, nullptr, LoadStrategy::AddDefaultInstances | LoadStrategy::LoadModel);
    if (model.objects.empty())
        throw std::runtime_error("The calibration model has no objects: " + relative);
    BoundingBoxf3 all;
    for (ModelObject* object : model.objects) {
        object->ensure_on_bed();
        all.merge(object->bounding_box_exact());
    }
    const Vec2d shift = bed.center() - Vec2d(all.center().x(), all.center().y());
    for (ModelObject* object : model.objects) {
        object->translate_instances(Vec3d(shift.x(), shift.y(), 0.0));
        object->invalidate_bounding_box();
    }
    return model;
}

// Plater::cut_horizontal: keeps the part below or above [z].
void cut_horizontal(Model& model, std::size_t index, double z, ModelObjectCutAttributes attributes)
{
    ModelObject* object = model.objects[index];
    const Vec3d offset = object->instances.front()->get_offset();
    Cut cut(object, 0, Geometry::translation_transform(z * Vec3d::UnitZ() - offset), attributes);
    const ModelObjectPtrs& pieces = cut.perform_with_plane();
    if (pieces.empty())
        return;
    std::vector<ModelObject*> added;
    for (const ModelObject* piece : pieces)
        added.push_back(model.add_object(*piece));
    model.delete_object(index);
    for (ModelObject* piece : added) {
        piece->invalidate_bounding_box();
        piece->ensure_on_bed();
    }
}

// Plater::_calib_assign_filament.
void assign_filament(Model& model, int filament)
{
    if (filament <= 0)
        return;
    for (ModelObject* object : model.objects) {
        object->config.set_key_value("extruder", new ConfigOptionInt(filament + 1));
        for (ModelVolume* volume : object->volumes)
            volume->config.erase("extruder");
    }
}

Calib_Params params_of(const CalibrationRequest& request, CalibMode mode)
{
    Calib_Params params;
    params.mode = mode;
    params.filament_id = request.filament;
    params.extruder_id = 0;
    params.start = request.start;
    params.end = request.end;
    params.step = request.step;
    params.print_numbers = request.print_numbers;
    params.speeds = request.speeds;
    params.accelerations = request.accelerations;
    params.freqStartX = request.freq_start_x;
    params.freqEndX = request.freq_end_x;
    params.freqStartY = request.freq_start_y;
    params.freqEndY = request.freq_end_y;
    params.test_model = request.test_model;
    params.shaper_type = request.shaper_type;
    params.vfa_layer_height = request.vfa_layer_height;
    params.nozzle_based_resize = request.nozzle_based_resize;
    return params;
}

void check_range(const CalibrationRequest& r)
{
    using T = CalibrationTest;
    const bool stepped = r.test == T::PaLine || r.test == T::PaPattern || r.test == T::PaTower || r.test == T::TemperatureTower ||
                         r.test == T::MaxVolumetricSpeed || r.test == T::Vfa || r.test == T::Retraction;
    if (stepped && r.step == 0.0)
        throw std::invalid_argument("The step can't be zero");
}

struct Built {
    Model model;
    // Plate of each object (by index), for a test spread over several plates.
    std::vector<int> plates;
    std::optional<Calib_Params> params;
    std::string name;
    std::vector<std::string> notes;
};

// --- pressure advance ---------------------------------------------------------

void pa_common(Settings& s)
{
    s.set("overhang_reverse", new ConfigOptionBool(false));
    s.set("precise_z_height", new ConfigOptionBool(false));
    s.set("wipe_inward", new ConfigOptionBool(false));
    s.set("retract_after_outer_wall", new ConfigOptionBool(false));
    s.set("resonance_avoidance", new ConfigOptionBool(false));
}

void pa_pattern(Settings& s, const Calib_Params& params, bool is_bbl, Built& out)
{
    std::vector<double> speeds = params.speeds;
    std::vector<double> accels = params.accelerations;
    const double nozzle = s.nozzle_diameter(params.extruder_id);
    s.set_all_bools("filament_retract_when_changing_layer", false);
    s.set_all_bools("filament_wipe", false);
    s.set_all_bools("wipe", false);
    s.set_all_bools("retract_when_changing_layer", false);
    s.set("resonance_avoidance", new ConfigOptionBool(false));

    // The acceleration the test prints with: the outer wall's, else the inner wall's, else the default.
    double accel = s.config.get_abs_value_at("outer_wall_acceleration", std::size_t(params.extruder_id));
    if (accel == 0)
        accel = s.config.get_abs_value_at("inner_wall_acceleration", std::size_t(params.extruder_id));
    if (accel == 0)
        accel = s.config.get_abs_value_at("default_acceleration", std::size_t(params.extruder_id));
    if (accels.empty()) {
        accels.assign({accel});
        out.notes.push_back("No accelerations provided for calibration. Use default acceleration value " + std::to_string(long(accel)) + "mm/s²");
    } else {
        accel = *std::max_element(accels.begin(), accels.end());
    }
    s.set_all("outer_wall_acceleration", accel);
    s.set("print_sequence", new ConfigOptionEnum<PrintSequence>(PrintSequence::ByLayer));

    if (!s.has_junction_deviation() && s.config.get_abs_value_at("default_jerk", std::size_t(params.extruder_id)) > 0) {
        double jerk = s.config.get_abs_value_at("outer_wall_jerk", std::size_t(params.extruder_id));
        if (jerk == 0)
            jerk = s.config.get_abs_value_at("inner_wall_jerk", std::size_t(params.extruder_id));
        if (jerk == 0)
            jerk = s.config.get_abs_value_at("default_jerk", std::size_t(params.extruder_id));
        for (const char* key : {"default_jerk", "outer_wall_jerk", "inner_wall_jerk", "top_surface_jerk", "infill_jerk", "travel_jerk"})
            s.set_all(key, jerk);
    }
    if (s.has_junction_deviation())
        s.set_all("default_junction_deviation", 0);

    const SuggestedConfigCalibPAPattern suggested;
    for (const auto& [key, values] : suggested.floats_pairs)
        s.set_all(key, values[0]);
    for (const auto& [key, ratio] : suggested.nozzle_ratio_pairs)
        s.set(key, new ConfigOptionFloatOrPercent(nozzle * ratio / 100, false));
    for (const auto& [key, value] : suggested.int_pairs)
        s.set(key, new ConfigOptionInt(value));
    s.set(suggested.brim_pair.first, new ConfigOptionEnum<BrimType>(suggested.brim_pair.second));
    s.set("enable_wrapping_detection", new ConfigOptionBool(false));

    // The outer wall speed: the best for the test, capped by the max volumetric speed.
    if (speeds.empty()) {
        const double speed = CalibPressureAdvance::find_optimal_PA_speed(s.config, s.config.get_abs_value("line_width", nozzle),
                                                                         s.config.opt_float("layer_height"), params.extruder_id, params.filament_id);
        s.set_all("outer_wall_speed", speed);
        speeds.assign({speed});
        out.notes.push_back("No speeds provided for calibration. Use default optimal speed " + std::to_string(long(speed)) + "mm/s");
    } else if (speeds.size() == 1) {
        s.set_all("outer_wall_speed", speeds.front());
    }

    // The "handle" cube each test pattern hangs off, as the desktop adds it (a primitive in the middle of the bed).
    const BoundingBoxf bed = s.bed();
    const double side = std::max(bed.size().x(), bed.size().y()) * 0.1;
    ModelObject* cube = out.model.add_object("Cube", "", TriangleMesh(its_make_cube(side, side, side)));
    cube->add_instance();
    cube->center_around_origin();
    cube->instances.front()->set_offset(Vec3d(bed.center().x(), bed.center().y(), 0));
    cube->ensure_on_bed();

    // Holds [params] by reference: only for placing the tests, while they live.
    auto pattern = std::make_unique<CalibPressureAdvancePattern>(params, s.config, is_bbl, *cube, Vec3d::Zero());

    // Arrange one pattern-sized footprint per test (speeds × accelerations) to find where each goes.
    BoundingBoxf3 box = cube->raw_bounding_box();
    cube->scale((pattern->print_size_x() + 4) / box.size().x(), (pattern->print_size_y() + 4) / box.size().y(), pattern->max_layer_z() / box.size().z());
    arrangement::ArrangePolygons arranged;
    {
        arrangement::ArrangeParams ap;
        const Points bed_points = arrangement::get_shrink_bedpts(&s.config, ap);
        for (std::size_t i = 0; i < speeds.size() * accels.size(); ++i) {
            arrangement::ArrangePolygon p;
            cube->instances.front()->get_arrange_polygon(&p);
            p.bed_idx = 0;
            arranged.emplace_back(p);
        }
        arrangement::arrange(arranged, bed_points, ap);
    }
    box = cube->raw_bounding_box();
    cube->scale(pattern->handle_xy_size() / box.size().x(), pattern->handle_xy_size() / box.size().y(), pattern->max_layer_z() / box.size().z());

    for (std::size_t test = 0; test < arranged.size(); ++test) {
        const auto& item = arranged[test];
        const double speed = speeds[test % speeds.size()];
        const double acceleration = accels[test / speeds.size()];
        ModelObject* object = test == 0 ? cube : out.model.add_object(*cube);
        object->name = "pa_pattern_" + std::to_string(int(speed)) + "_" + std::to_string(int(acceleration));
        if (speeds.size() > 1)
            object->config.set_key_value("outer_wall_speed", new ConfigOptionFloatsNullable(1, speed));
        if (accels.size() > 1)
            object->config.set_key_value("outer_wall_acceleration", new ConfigOptionFloatsNullable(1, acceleration));
        const Vec3d offset(unscale<double>(item.translation(X)), unscale<double>(item.translation(Y)), 0);
        object->instances.front()->set_offset(offset + pattern->handle_pos_offset());
        object->ensure_on_bed();
        out.plates.push_back(std::max(item.bed_idx, 0));
    }
}

void pa_tower(Settings& s, const Calib_Params& params, Built& out)
{
    out.model = load_test_model("/calib/pressure_advance/tower_with_seam.drc", s.bed());
    s.set("enable_wrapping_detection", new ConfigOptionBool(false));
    s.set("slow_down_layer_time", new ConfigOptionFloats{1.0f});
    ModelObject* object = out.model.objects[0];
    auto& config = object->config;
    config.set_key_value("alternate_extra_wall", new ConfigOptionBool(false));
    s.update_speed_parameter("outer_wall_speed");
    s.update_speed_parameter("inner_wall_speed");
    config.set_key_value("seam_position", new ConfigOptionEnum<SeamPosition>(spRear));
    config.set_key_value("wall_loops", new ConfigOptionInt(2));
    config.set_key_value("top_shell_layers", new ConfigOptionInt(0));
    config.set_key_value("bottom_shell_layers", new ConfigOptionInt(0));
    config.set_key_value("sparse_infill_density", new ConfigOptionPercent(0));
    config.set_key_value("brim_type", new ConfigOptionEnum<BrimType>(btEar));
    config.set_key_value("brim_object_gap", new ConfigOptionFloat(.0f));
    config.set_key_value("brim_ears_max_angle", new ConfigOptionFloat(135.f));
    config.set_key_value("brim_width", new ConfigOptionFloat(6.f));
    config.set_key_value("seam_slope_type", new ConfigOptionEnum<SeamScarfType>(SeamScarfType::None));
    s.set("max_volumetric_extrusion_rate_slope", new ConfigOptionFloat(0));

    const double height = std::ceil((params.end - params.start) / params.step) + 1;
    if (height < object->bounding_box_exact().size().z())
        cut_horizontal(out.model, 0, height, ModelObjectCutAttribute::KeepLower);
}

// --- flow rate -------------------------------------------------------------

void flow_rate(Settings& s, const CalibrationRequest& r, Built& out)
{
    const char* file = r.linear ? (r.pass == 1 ? "/calib/filament_flow/Orca-LinearFlow.3mf" : "/calib/filament_flow/Orca-LinearFlow_fine.3mf")
                                : (r.pass == 1 ? "/calib/filament_flow/flowrate-test-pass1.3mf" : "/calib/filament_flow/flowrate-test-pass2.3mf");
    out.model = load_test_model(file, s.bed());

    // adjust_settings_for_flowrate_calib. The model is made for a 0.4 nozzle: z scales to ten layers.
    const float nozzle = float(s.nozzle_diameter());
    const float xy_scale = nozzle / 0.6f;
    double first_layer_height = s.config.opt_float("initial_layer_print_height");
    const double layer_height = nozzle / 2.0;
    first_layer_height = std::max(first_layer_height, layer_height);
    const double z_scale = (first_layer_height + 9 * layer_height) / 2;
    // The selection's scaling: about the middle of all the objects, so they keep apart.
    {
        BoundingBoxf3 all;
        for (const ModelObject* object : out.model.objects)
            all.merge(object->bounding_box_exact());
        const Vec3d scale = xy_scale > 1.2f ? Vec3d(xy_scale, xy_scale, z_scale) : Vec3d(1, 1, z_scale);
        const Vec3d centre = all.center();
        for (ModelObject* object : out.model.objects)
            for (ModelInstance* instance : object->instances) {
                instance->set_scaling_factor(instance->get_scaling_factor().cwiseProduct(scale));
                Vec3d offset = instance->get_offset();
                offset.x() = centre.x() + (offset.x() - centre.x()) * scale.x();
                offset.y() = centre.y() + (offset.y() - centre.y()) * scale.y();
                instance->set_offset(offset);
            }
    }
    const double current_flow = s.filament_value("filament_flow_ratio");
    const float infill_line_width = nozzle * 1.2f;
    const std::vector<double> internal_solid = s.max_speed_parameter_value("internal_solid_infill_speed", infill_line_width, float(layer_height), r.linear, r.pass);
    const std::vector<double> top_surface = s.max_speed_parameter_value("top_surface_speed", infill_line_width, float(layer_height), r.linear, r.pass);
    const auto& patterns = ConfigOptionEnum<InfillPattern>::get_enum_values();
    const auto pattern = patterns.find(r.top_pattern);
    const InfillPattern top = pattern == patterns.end() ? ipMonotonic : InfillPattern(pattern->second);

    for (ModelObject* object : out.model.objects) {
        object->ensure_on_bed();
        auto& c = object->config;
        c.set_key_value("wall_loops", new ConfigOptionInt(1));
        c.set_key_value("only_one_wall_top", new ConfigOptionBool(true));
        c.set_key_value("thick_internal_bridges", new ConfigOptionBool(false));
        c.set_key_value("enable_extra_bridge_layer", new ConfigOptionEnum<EnableExtraBridgeLayer>(eblDisabled));
        c.set_key_value("internal_bridge_density", new ConfigOptionPercent(100));
        c.set_key_value("sparse_infill_density", new ConfigOptionPercent(35));
        c.set_key_value("min_width_top_surface", new ConfigOptionFloatOrPercent(100, true));
        c.set_key_value("bottom_shell_layers", new ConfigOptionInt(2));
        c.set_key_value("top_shell_layers", new ConfigOptionInt(5));
        c.set_key_value("top_shell_thickness", new ConfigOptionFloat(0));
        c.set_key_value("bottom_shell_thickness", new ConfigOptionFloat(0));
        c.set_key_value("detect_thin_wall", new ConfigOptionBool(true));
        c.set_key_value("filter_out_gap_fill", new ConfigOptionFloat(0));
        c.set_key_value("sparse_infill_pattern", new ConfigOptionEnum<InfillPattern>(ipRectilinear));
        c.set_key_value("top_surface_line_width", new ConfigOptionFloatOrPercent(infill_line_width, false));
        c.set_key_value("internal_solid_infill_line_width", new ConfigOptionFloatOrPercent(infill_line_width, false));
        c.set_key_value("top_surface_pattern", new ConfigOptionEnum<InfillPattern>(top));
        const auto* top_solid_flow = dynamic_cast<const ConfigOptionFloatsNullable*>(c.option("top_solid_infill_flow_ratio"));
        c.set_key_value("top_solid_infill_flow_ratio", new ConfigOptionFloatsNullable(top_solid_flow ? top_solid_flow->size() : 1, 1.0f));
        c.set_key_value("infill_direction", new ConfigOptionFloat(45));
        c.set_key_value("solid_infill_direction", new ConfigOptionFloat(135));
        c.set_key_value("center_of_surface_pattern", new ConfigOptionEnum<CenterOfSurfacePattern>(CenterOfSurfacePattern::Each_Surface));
        c.set_key_value("separated_infills", new ConfigOptionBool(false));
        c.set_key_value("align_infill_direction_to_model", new ConfigOptionBool(true));
        c.set_key_value("ironing_type", new ConfigOptionEnum<IroningType>(IroningType::NoIroning));
        c.set_key_value("internal_solid_infill_speed", new ConfigOptionFloatsNullable(internal_solid));
        c.set_key_value("top_surface_speed", new ConfigOptionFloatsNullable(top_surface));
        c.set_key_value("seam_slope_type", new ConfigOptionEnum<SeamScarfType>(SeamScarfType::None));
        c.set_key_value("gap_fill_target", new ConfigOptionEnum<GapFillTarget>(GapFillTarget::gftNowhere));
        s.set("max_volumetric_extrusion_rate_slope", new ConfigOptionFloat(0));
        s.set("enable_volumetric_speeds", new ConfigOptionBool(false));
        c.set_key_value("calib_flowrate_topinfill_special_order", new ConfigOptionBool(true));
        c.set_key_value("top_surface_fill_order", new ConfigOptionEnum<SurfaceFillOrder>(SurfaceFillOrder::Default));

        // The flow change is in the object's name: flowrate_xxx, with "m" for minus.
        std::string name = object->name.size() > 9 ? object->name.substr(9) : std::string();
        if (!name.empty() && name[0] == 'm')
            name[0] = '-';
        const std::string locale = std::setlocale(LC_NUMERIC, nullptr);
        std::setlocale(LC_NUMERIC, "C");
        float modifier = 1.0f;
        try {
            modifier = std::stof(name);
        } catch (...) {
        }
        std::setlocale(LC_NUMERIC, locale.c_str());
        if (r.linear)
            c.set_key_value("print_flow_ratio", new ConfigOptionFloat((current_flow + modifier) / current_flow));
        else
            c.set_key_value("print_flow_ratio", new ConfigOptionFloat(1.0f + modifier / 100.f));
    }
    s.set("layer_height", new ConfigOptionFloat(layer_height));
    s.set("alternate_extra_wall", new ConfigOptionBool(false));
    s.set("initial_layer_print_height", new ConfigOptionFloat(first_layer_height));
    s.set("reduce_crossing_wall", new ConfigOptionBool(true));
    s.set("enable_wrapping_detection", new ConfigOptionBool(false));
    s.set("resonance_avoidance", new ConfigOptionBool(false));
}

// --- temperature tower ---------------------------------------------------

void temperature_tower(Settings& s, const Calib_Params& params, Built& out)
{
    constexpr double base_nozzle = 0.4;
    constexpr double block_height = 10.0;
    constexpr int temp_step = 5;
    out.model = load_test_model("/calib/temperature_tower/temperature_tower.drc", s.bed());
    const long start_temp = lround(params.start);
    double nozzle = s.nozzle_diameter(params.extruder_id);
    if (nozzle <= 0.0)
        nozzle = base_nozzle;
    const double nozzle_scale = nozzle / base_nozzle;

    // The tower's blocks run from 500 °C down; cut off those above the end and below the start.
    long blocks = lround((500 - params.end) / temp_step + 1);
    if (blocks > 0) {
        const double height = blocks * block_height - EPSILON;
        if (height < out.model.objects[0]->bounding_box_exact().size().z())
            cut_horizontal(out.model, 0, height, ModelObjectCutAttribute::KeepLower);
    }
    blocks = lround((500 - params.start) / temp_step);
    if (blocks > 0) {
        const double height = blocks * block_height + EPSILON;
        if (height < out.model.objects[0]->bounding_box_exact().size().z())
            cut_horizontal(out.model, 0, height, ModelObjectCutAttribute::KeepUpper);
    }
    ModelObject* object = out.model.objects[0];
    if (params.nozzle_based_resize && std::abs(nozzle_scale - 1.0) > EPSILON)
        object->scale(nozzle_scale, nozzle_scale, nozzle_scale);
    object->ensure_on_bed();

    s.set("resonance_avoidance", new ConfigOptionBool(false));
    s.set_all_ints("nozzle_temperature_initial_layer", int(start_temp));
    s.set_all_ints("nozzle_temperature", int(start_temp));
    auto& c = object->config;
    if (params.nozzle_based_resize)
        c.set_key_value("layer_height", new ConfigOptionFloat(nozzle / 2));
    c.set_key_value("brim_type", new ConfigOptionEnum<BrimType>(btOuterOnly));
    c.set_key_value("brim_width", new ConfigOptionFloat(5.0));
    c.set_key_value("brim_object_gap", new ConfigOptionFloat(0.0));
    c.set_key_value("alternate_extra_wall", new ConfigOptionBool(false));
    c.set_key_value("seam_slope_type", new ConfigOptionEnum<SeamScarfType>(SeamScarfType::None));
    c.set_key_value("overhang_reverse", new ConfigOptionBool(false));
    c.set_key_value("precise_z_height", new ConfigOptionBool(false));
    s.set("enable_wrapping_detection", new ConfigOptionBool(false));
    if (params.nozzle_based_resize)
        s.set("initial_layer_print_height", new ConfigOptionFloat(nozzle / 2));
}

// --- max volumetric speed ------------------------------------------------

void max_volumetric_speed(Settings& s, const Calib_Params& params, Built& out)
{
    out.model = load_test_model("/calib/volumetric_speed/SpeedTestStructure.drc", s.bed());
    ModelObject* object = out.model.objects[0];
    const BoundingBoxf bed = s.bed();
    const double scale = (bed.size().x() - 10) / object->bounding_box_exact().size().x();
    if (scale < 1.0)
        object->scale(scale, 1, 1);
    const double nozzle = s.nozzle_diameter(params.extruder_id);
    const double line_width = nozzle * 1.75;
    const double layer_height = nozzle * 0.8;
    s.raise_all("max_layer_height", layer_height);
    s.set_all("filament_max_volumetric_speed", std::max(s.filament_value("filament_max_volumetric_speed"), 200.0));
    s.set("slow_down_layer_time", new ConfigOptionFloats{0.0});
    s.set("resonance_avoidance", new ConfigOptionBool(false));
    auto& c = object->config;
    c.set_key_value("enable_overhang_speed", new ConfigOptionBoolsNullable(1, false));
    c.set_key_value("wall_loops", new ConfigOptionInt(1));
    c.set_key_value("alternate_extra_wall", new ConfigOptionBool(false));
    c.set_key_value("top_shell_layers", new ConfigOptionInt(0));
    c.set_key_value("bottom_shell_layers", new ConfigOptionInt(0));
    c.set_key_value("sparse_infill_density", new ConfigOptionPercent(0));
    c.set_key_value("outer_wall_line_width", new ConfigOptionFloatOrPercent(line_width, false));
    c.set_key_value("layer_height", new ConfigOptionFloat(layer_height));
    c.set_key_value("brim_type", new ConfigOptionEnum<BrimType>(btOuterAndInner));
    c.set_key_value("brim_width", new ConfigOptionFloat(5.0));
    c.set_key_value("brim_object_gap", new ConfigOptionFloat(0.0));
    c.set_key_value("precise_z_height", new ConfigOptionBool(false));
    s.set("timelapse_type", new ConfigOptionEnum<TimelapseType>(tlTraditional));
    s.set("spiral_mode", new ConfigOptionBool(true));
    s.set("spiral_starting_flow_ratio", new ConfigOptionFloat(1));
    s.set("max_volumetric_extrusion_rate_slope", new ConfigOptionFloat(0));
    s.set("enable_wrapping_detection", new ConfigOptionBool(false));

    const double height = (params.end - params.start + 1) / params.step;
    if (height < object->bounding_box_exact().size().z())
        cut_horizontal(out.model, 0, height, ModelObjectCutAttribute::KeepLower);

    // The generator steps speeds in mm/s: the volumetric range over the line's mm³ per mm.
    Calib_Params scaled = params;
    const double mm3_per_mm = Flow(float(line_width), float(layer_height), float(nozzle)).mm3_per_mm() * s.filament_value("filament_flow_ratio");
    scaled.end = params.end / mm3_per_mm;
    scaled.start = params.start / mm3_per_mm;
    scaled.step = params.step / mm3_per_mm;
    out.params = scaled;
}

// --- retraction ------------------------------------------------------------

void retraction(Settings& s, const Calib_Params& params, Built& out)
{
    out.model = load_test_model("/calib/retraction/retraction_tower.drc", s.bed());
    ModelObject* object = out.model.objects[0];
    s.set("enable_wrapping_detection", new ConfigOptionBool(false));
    s.set("wipe_inward", new ConfigOptionBool(false));
    s.set("retract_after_outer_wall", new ConfigOptionBool(false));
    const float nozzle = float(s.nozzle_diameter(params.extruder_id));
    const float layer_height = nozzle <= 0.1f ? 0.05f : nozzle <= 0.2f ? 0.1f : 0.2f;
    s.raise_all("max_layer_height", layer_height);
    s.set("resonance_avoidance", new ConfigOptionBool(false));
    s.set("use_firmware_retraction", new ConfigOptionBool(false));
    auto& c = object->config;
    c.set_key_value("wall_loops", new ConfigOptionInt(2));
    c.set_key_value("top_shell_layers", new ConfigOptionInt(0));
    c.set_key_value("bottom_shell_layers", new ConfigOptionInt(3));
    c.set_key_value("sparse_infill_density", new ConfigOptionPercent(0));
    s.set("initial_layer_print_height", new ConfigOptionFloat(layer_height));
    c.set_key_value("layer_height", new ConfigOptionFloat(layer_height));
    c.set_key_value("alternate_extra_wall", new ConfigOptionBool(false));
    c.set_key_value("seam_position", new ConfigOptionEnum<SeamPosition>(spAligned));
    c.set_key_value("wall_sequence", new ConfigOptionEnum<WallSequence>(WallSequence::InnerOuter));
    c.set_key_value("overhang_reverse", new ConfigOptionBool(false));
    c.set_key_value("precise_z_height", new ConfigOptionBool(false));
    c.set_key_value("seam_slope_type", new ConfigOptionEnum<SeamScarfType>(SeamScarfType::None));
    const double height = 1.0 + 0.4 + (params.end - params.start) / params.step - EPSILON;
    if (height < object->bounding_box_exact().size().z())
        cut_horizontal(out.model, 0, height, ModelObjectCutAttribute::KeepLower);
}

// --- VFA ---------------------------------------------------------------------

// VFA_Test_Dlg::on_start: an end speed beyond the filament's max volumetric speed
// would be clamped, so the upper blocks wouldn't print at their speeds. With
// auto-adjust (and resizing, which lets the layer height change) the layer height
// drops to the largest a compatible process uses that reaches the end speed, or
// failing that to the smallest, with the end speed lowered to what it reaches.
// The desktop asks before lowering the speed; here it's done and noted.
void vfa_auto_adjust(const Settings& s, const CalibrationRequest& request, PresetCatalog* catalog, Calib_Params& params,
                     std::vector<std::string>& notes)
{
    const double nozzle = s.nozzle_diameter(params.extruder_id) > 0.0 ? s.nozzle_diameter(params.extruder_id) : vfa_base_nozzle_diameter;
    const double preset_lh = s.config.opt_float("layer_height") > 0.0 ? s.config.opt_float("layer_height") : nozzle / 2.0;
    const double default_lh = params.nozzle_based_resize ? nozzle / 2.0 : preset_lh;
    const double max_volumetric = s.filament_value("filament_max_volumetric_speed");
    const double min_lh = s.float_at("min_layer_height");
    const double max_lh = s.float_at("max_layer_height");
    double line_width = s.config.get_abs_value("outer_wall_line_width", nozzle);
    if (line_width <= 0.0)
        line_width = s.config.get_abs_value("line_width", nozzle);
    if (line_width <= 0.0)
        line_width = nozzle;
    const auto limit = [&](double lh) {
        const double mm3_per_mm = Flow(float(line_width), float(lh), float(nozzle)).mm3_per_mm();
        return mm3_per_mm > 0.0 ? max_volumetric / mm3_per_mm : 1e9;
    };
    if (max_volumetric <= 0.0 || params.end <= limit(default_lh))
        return;
    char buffer[400];
    if (!request.auto_adjust || !params.nozzle_based_resize || catalog == nullptr || !request.presets) {
        std::snprintf(buffer, sizeof(buffer),
                      "The end speed (%.0f mm/s) exceeds the filament's maximum volumetric speed (%.1f mm³/s), which limits the outer wall "
                      "to about %.0f mm/s: the upper blocks will print at that speed.",
                      params.end, max_volumetric, limit(default_lh));
        notes.emplace_back(buffer);
        return;
    }
    // The layer heights of the processes compatible with the printer, within its limits.
    std::vector<double> candidates;
    const PresetSelection& selection = *request.presets;
    for (const std::string& process : catalog->compatible_presets(selection.vendor, selection.printer).processes) {
        PresetSelection other = selection;
        other.process = process;
        try {
            const auto values = catalog->config_values(other, {"layer_height"});
            const auto it = values.find("layer_height");
            if (it == values.end())
                continue;
            const double lh = std::stod(it->second);
            if (lh <= 0.0 || (min_lh > 0.0 && lh < min_lh - 1e-6) || (max_lh > 0.0 && lh > max_lh + 1e-6))
                continue;
            candidates.push_back(lh);
        } catch (const std::exception&) {
        }
    }
    std::sort(candidates.begin(), candidates.end());
    candidates.erase(std::unique(candidates.begin(), candidates.end(), [](double a, double b) { return std::abs(a - b) < 1e-6; }), candidates.end());
    double chosen = 0.0;
    for (auto it = candidates.rbegin(); it != candidates.rend(); ++it)
        if (*it <= default_lh + 1e-6 && limit(*it) >= params.end) {
            chosen = *it;
            break;
        }
    if (chosen > 0.0) {
        params.vfa_layer_height = chosen;
        std::snprintf(buffer, sizeof(buffer),
                      "The end speed (%.0f mm/s) exceeds the filament's maximum volumetric speed (%.1f mm³/s) at the default layer height "
                      "(%.2f mm). The layer height has been reduced to %.2f mm (a value used by this printer's profiles) so the tower can "
                      "reach the requested speed.",
                      params.end, max_volumetric, default_lh, chosen);
    } else if (!candidates.empty()) {
        const double smallest = candidates.front();
        double new_end = std::floor(limit(smallest) / params.step) * params.step;
        if (new_end < params.start + params.step)
            new_end = params.start + params.step;
        std::snprintf(buffer, sizeof(buffer),
                      "Even at the smallest layer height used by this printer's profiles (%.2f mm) the end speed (%.0f mm/s) exceeds the "
                      "filament's maximum volumetric speed (%.1f mm³/s). The layer height is %.2f mm and the end speed lowered to %.0f mm/s.",
                      smallest, params.end, max_volumetric, smallest, new_end);
        params.end = new_end;
        params.vfa_layer_height = smallest;
    } else {
        std::snprintf(buffer, sizeof(buffer),
                      "The end speed (%.0f mm/s) exceeds the filament's maximum volumetric speed (%.1f mm³/s), which limits the outer wall "
                      "to about %.0f mm/s: the upper blocks will print at that speed.",
                      params.end, max_volumetric, limit(default_lh));
    }
    notes.emplace_back(buffer);
}

void vfa(Settings& s, const Calib_Params& params, Built& out)
{
    out.model = load_test_model("/calib/vfa/vfa.drc", s.bed());
    double nozzle = s.nozzle_diameter(params.extruder_id);
    if (nozzle <= 0.0)
        nozzle = vfa_base_nozzle_diameter;
    const double layer_height = params.vfa_layer_height > 0.0 ? params.vfa_layer_height : nozzle / 2.0;
    const double height = vfa_base_block_height * ((params.end - params.start) / params.step + 1) - EPSILON;
    if (height < out.model.objects[0]->bounding_box_exact().size().z())
        cut_horizontal(out.model, 0, height, ModelObjectCutAttribute::KeepLower);
    ModelObject* object = out.model.objects[0];
    if (params.nozzle_based_resize) {
        const double xy = nozzle / vfa_base_nozzle_diameter;
        const double z = (vfa_layers_per_block * layer_height) / vfa_base_block_height;
        if (std::abs(xy - 1.0) > EPSILON || std::abs(z - 1.0) > EPSILON)
            object->scale(xy, xy, z);
    }
    object->ensure_on_bed();
    s.set("resonance_avoidance", new ConfigOptionBool(false));
    s.set("slow_down_layer_time", new ConfigOptionFloats{0.0});
    s.set_all_bools("enable_overhang_speed", false);
    s.set("timelapse_type", new ConfigOptionEnum<TimelapseType>(tlTraditional));
    s.set("wall_loops", new ConfigOptionInt(1));
    s.set("alternate_extra_wall", new ConfigOptionBool(false));
    s.set("top_shell_layers", new ConfigOptionInt(0));
    s.set("bottom_shell_layers", new ConfigOptionInt(1));
    s.set("sparse_infill_density", new ConfigOptionPercent(0));
    s.set("detect_thin_wall", new ConfigOptionBool(false));
    s.set("spiral_mode", new ConfigOptionBool(true));
    s.set("enable_wrapping_detection", new ConfigOptionBool(false));
    s.set("precise_z_height", new ConfigOptionBool(false));
    if (params.nozzle_based_resize) {
        s.set("initial_layer_print_height", new ConfigOptionFloat(layer_height));
        object->config.set_key_value("layer_height", new ConfigOptionFloat(layer_height));
    }
    object->config.set_key_value("brim_type", new ConfigOptionEnum<BrimType>(btOuterOnly));
    object->config.set_key_value("brim_width", new ConfigOptionFloat(3.0));
    object->config.set_key_value("brim_object_gap", new ConfigOptionFloat(0.0));
    Calib_Params calib = params;
    calib.vfa_layer_height = params.nozzle_based_resize ? layer_height : 0.0;
    out.params = calib;
}

// --- input shaping and cornering ------------------------------------------

// The settings the ringing towers share (input shaping frequency and damping, cornering).
void ringing_tower(Settings& s, bool set_layer_height)
{
    s.zero_pressure_advance_where_disabled();
    s.set("resonance_avoidance", new ConfigOptionBool(false));
    s.set("slow_down_layer_time", new ConfigOptionFloats{0.0});
    s.set("slow_down_min_speed", new ConfigOptionFloats{0.0});
    s.set("slow_down_for_layer_cooling", new ConfigOptionBools{false});
    if (set_layer_height)
        s.set("layer_height", new ConfigOptionFloat(0.2));
    s.set_all_bools("enable_overhang_speed", false);
    s.set("timelapse_type", new ConfigOptionEnum<TimelapseType>(tlTraditional));
    s.set("wall_loops", new ConfigOptionInt(1));
    s.set("top_shell_layers", new ConfigOptionInt(0));
    s.set("bottom_shell_layers", new ConfigOptionInt(1));
    s.set("sparse_infill_density", new ConfigOptionPercent(0));
    s.set("detect_thin_wall", new ConfigOptionBool(false));
    s.set("spiral_mode", new ConfigOptionBool(true));
    s.set("spiral_mode_smooth", new ConfigOptionBool(false));
    s.set("bottom_surface_pattern", new ConfigOptionEnum<InfillPattern>(ipRectilinear));
    const double max_speed = std::min(s.float_at("machine_max_speed_x"), s.float_at("machine_max_speed_y"));
    const double max_acceleration = s.float_at("machine_max_acceleration_extruding");
    s.set_all("outer_wall_speed", max_speed);
    s.set_all("default_acceleration", max_acceleration);
    s.set_all("outer_wall_acceleration", max_acceleration);
    s.set("precise_z_height", new ConfigOptionBool(false));
}

void tower_brim(ModelObject& object)
{
    object.config.set_key_value("brim_type", new ConfigOptionEnum<BrimType>(btOuterOnly));
    object.config.set_key_value("brim_width", new ConfigOptionFloat(3.0));
    object.config.set_key_value("brim_object_gap", new ConfigOptionFloat(0.0));
}

void input_shaping(Settings& s, const Calib_Params& params, bool frequency, Built& out)
{
    out.model = load_test_model(params.test_model < 1 ? "/calib/input_shaping/ringing_tower.drc" : "/calib/input_shaping/fast_tower_test.drc", s.bed());
    const auto* flavor = s.config.option<ConfigOptionEnum<GCodeFlavor>>("gcode_flavor");
    if (s.has_junction_deviation()) {
        s.set("machine_max_junction_deviation",
              new ConfigOptionFloats{std::max(s.float_at("machine_max_junction_deviation"), 0.25)});
        s.set_all("default_junction_deviation", 0);
    } else {
        const double jerk = flavor != nullptr && flavor->value == GCodeFlavor::gcfKlipper ? 5.0 : 10.0;
        s.set("machine_max_jerk_x", new ConfigOptionFloats{std::max(s.float_at("machine_max_jerk_x"), jerk)});
        s.set("machine_max_jerk_y", new ConfigOptionFloats{std::max(s.float_at("machine_max_jerk_y"), jerk)});
        s.set_all("default_jerk", 0);
    }
    s.set("input_shaping_emit", new ConfigOptionBool(false));
    // Damping keeps the profile's layer height; the frequency test prints at 0.2 mm.
    ringing_tower(s, frequency);
    s.set("accel_to_decel_enable", new ConfigOptionBool(true));
    s.set("accel_to_decel_factor", new ConfigOptionPercent(100));
    tower_brim(*out.model.objects[0]);
}

void cornering(Settings& s, const Calib_Params& params, Built& out)
{
    const char* file = params.test_model == 0 ? "/calib/input_shaping/ringing_tower.drc"
                       : params.test_model == 1 ? "/calib/input_shaping/fast_tower_test.drc"
                                                : "/calib/cornering/SCV-V2.drc";
    out.model = load_test_model(file, s.bed());
    if (s.has_junction_deviation()) {
        s.set("machine_max_junction_deviation", new ConfigOptionFloats{params.end});
        s.set_all("default_junction_deviation", 0);
    } else {
        s.set("machine_max_jerk_x", new ConfigOptionFloats{params.end});
        s.set("machine_max_jerk_y", new ConfigOptionFloats{params.end});
        s.set_all("default_jerk", 0);
    }
    s.set("input_shaping_emit", new ConfigOptionBool(true));
    s.set("input_shaping_type", new ConfigOptionEnum<InputShaperType>(InputShaperType::Disable));
    s.set_all("filament_max_volumetric_speed", std::max(s.filament_value("filament_max_volumetric_speed"), 200.0));
    ringing_tower(s, false);
    tower_brim(*out.model.objects[0]);
}

} // namespace

std::map<std::string, std::string> calibration_values(const std::optional<PresetSelection>& presets,
                                                      const std::map<std::string, std::string>& overrides, int filament,
                                                      const std::vector<std::string>& keys, PresetCatalog* catalog)
{
    const Settings s(ConfigBuilder::resolve(presets, overrides, catalog, false), filament);
    std::map<std::string, std::string> out;
    for (const std::string& key : keys)
        if (auto value = s.value_of(key))
            out[key] = *value;
    return out;
}

std::map<std::string, std::string> calibration_apply(const std::optional<PresetSelection>& presets,
                                                     const std::map<std::string, std::string>& overrides, int filament,
                                                     const std::map<std::string, std::string>& values, PresetCatalog* catalog)
{
    const DynamicPrintConfig before = ConfigBuilder::resolve(presets, overrides, catalog, false);
    Settings s(before, filament);
    for (const auto& [key, text] : values)
        if (!s.set_value(key, text))
            throw std::invalid_argument("Not a value of " + key + ": " + text);
    return changes(before, s.config);
}

CalibrationPrinter calibration_printer(const std::optional<PresetSelection>& presets, const std::map<std::string, std::string>& overrides,
                                       int filament, PresetCatalog* catalog)
{
    const Settings s(ConfigBuilder::resolve(presets, overrides, catalog, false), filament);
    CalibrationPrinter out;
    const auto* flavor = s.config.option<ConfigOptionEnum<GCodeFlavor>>("gcode_flavor");
    const GCodeFlavor f = flavor != nullptr ? flavor->value : GCodeFlavor::gcfMarlinFirmware;
    out.gcode_flavor = ConfigOptionEnum<GCodeFlavor>::get_enum_names()[f];
    out.junction_deviation = s.has_junction_deviation();
    out.one_frequency_range = f == GCodeFlavor::gcfRepRapFirmware;

    // Tab.cpp's input_shaper_types_for_flavor, less Disable (calib_dlg's get_shaper_type_values).
    using I = InputShaperType;
    std::vector<I> types;
    switch (f) {
    case GCodeFlavor::gcfKlipper: types = {I::Default, I::ZV, I::MZV, I::ZVD, I::EI, I::TwoHumpEI, I::ThreeHumpEI}; break;
    case GCodeFlavor::gcfRepRapFirmware: types = {I::Default, I::MZV, I::ZVD, I::ZVDD, I::ZVDDD, I::EI2, I::EI3, I::DAA}; break;
    case GCodeFlavor::gcfMarlinFirmware: types = {I::ZV}; break;
    default: types = {I::Default}; break;
    }
    const ConfigOptionDef* def = s.config.def()->get("input_shaping_type");
    for (I type : types) {
        const std::size_t index = std::size_t(type);
        out.shaper_types.push_back(def != nullptr && index < def->enum_values.size() ? def->enum_values[index] : std::to_string(int(type)));
    }

    // Temp_Calibration_Dlg: the filament's recommended range in the tower's 5 °C steps, or PLA's.
    const auto* low = dynamic_cast<const ConfigOptionVector<int>*>(s.config.option("nozzle_temperature_range_low"));
    const auto* high = dynamic_cast<const ConfigOptionVector<int>*>(s.config.option("nozzle_temperature_range_high"));
    if (low != nullptr && high != nullptr && !low->values.empty() && !high->values.empty()) {
        const std::size_t i = std::size_t(std::max(filament, 0));
        const int lo = std::max((low->values[std::min(i, low->values.size() - 1)] + 4) / 5 * 5, 155);
        const int hi = std::min(high->values[std::min(i, high->values.size() - 1)] / 5 * 5, 500);
        if (hi >= lo + 5) {
            out.temperature_start = hi;
            out.temperature_end = lo;
        }
    }
    return out;
}

std::optional<CalibrationTest> calibration_test(const std::string& name)
{
    static const std::map<std::string, CalibrationTest> names = {
        {"pa_line", CalibrationTest::PaLine},
        {"pa_pattern", CalibrationTest::PaPattern},
        {"pa_tower", CalibrationTest::PaTower},
        {"flow_rate", CalibrationTest::FlowRate},
        {"temperature_tower", CalibrationTest::TemperatureTower},
        {"max_volumetric_speed", CalibrationTest::MaxVolumetricSpeed},
        {"vfa", CalibrationTest::Vfa},
        {"retraction", CalibrationTest::Retraction},
        {"input_shaping_frequency", CalibrationTest::InputShapingFrequency},
        {"input_shaping_damping", CalibrationTest::InputShapingDamping},
        {"cornering", CalibrationTest::Cornering},
    };
    const auto it = names.find(name);
    return it == names.end() ? std::nullopt : std::optional<CalibrationTest>(it->second);
}

CalibrationSetup make_calibration(const CalibrationRequest& request, PresetCatalog* catalog)
{
    check_range(request);
    // As given: the test's changes are what differs from these.
    const DynamicPrintConfig before = ConfigBuilder::resolve(request.presets, request.overrides, catalog, false);
    Settings s(before, request.filament);
    // PresetBundle::is_bbl_vendor: Bambu's own profiles.
    const bool is_bbl = request.presets && request.presets->vendor == "BBL";

    Built out;
    std::optional<Calib_Params> params;
    using T = CalibrationTest;
    switch (request.test) {
    case T::PaLine:
    case T::PaPattern:
    case T::PaTower: {
        out.name = "Pressure Advance Test";
        const CalibMode mode = request.test == T::PaLine ? CalibMode::Calib_PA_Line
                               : request.test == T::PaPattern ? CalibMode::Calib_PA_Pattern
                                                              : CalibMode::Calib_PA_Tower;
        const Calib_Params p = params_of(request, mode);
        pa_common(s);
        if (request.test == T::PaLine)
            out.model = load_test_model("/calib/pressure_advance/pressure_advance_test.drc", s.bed());
        else if (request.test == T::PaPattern)
            pa_pattern(s, p, is_bbl, out);
        else
            pa_tower(s, p, out);
        params = p;
        break;
    }
    case T::FlowRate:
        if (request.pass != 1 && request.pass != 2)
            throw std::invalid_argument("The flow rate test has passes 1 and 2");
        out.name = request.linear ? (request.pass == 2 ? "Orca YOLO Flow Calibration - Perfectionist version" : "Orca YOLO Flow Calibration")
                                  : "Flowrate Test - Pass" + std::to_string(request.pass);
        flow_rate(s, request, out);
        break;
    case T::TemperatureTower:
        out.name = "Nozzle temperature test";
        params = params_of(request, CalibMode::Calib_Temp_Tower);
        temperature_tower(s, *params, out);
        break;
    case T::MaxVolumetricSpeed:
        out.name = "Max volumetric speed test";
        max_volumetric_speed(s, params_of(request, CalibMode::Calib_Vol_speed_Tower), out);
        break;
    case T::Vfa: {
        out.name = "VFA test";
        Calib_Params p = params_of(request, CalibMode::Calib_VFA_Tower);
        p.vfa_layer_height = 0.0;
        vfa_auto_adjust(s, request, catalog, p, out.notes);
        vfa(s, p, out);
        break;
    }
    case T::Retraction:
        out.name = "Retraction";
        params = params_of(request, CalibMode::Calib_Retraction_tower);
        retraction(s, *params, out);
        break;
    case T::InputShapingFrequency:
        out.name = "Input shaping Frequency test";
        params = params_of(request, CalibMode::Calib_Input_shaping_freq);
        input_shaping(s, *params, true, out);
        break;
    case T::InputShapingDamping:
        out.name = "Input shaping Damping test";
        params = params_of(request, CalibMode::Calib_Input_shaping_damp);
        input_shaping(s, *params, false, out);
        break;
    case T::Cornering:
        out.name = "Cornering test";
        params = params_of(request, CalibMode::Calib_Cornering);
        cornering(s, *params, out);
        break;
    }
    if (out.params)
        params = out.params;
    assign_filament(out.model, request.filament);

    CalibrationSetup setup;
    setup.name = out.name;
    setup.notes = out.notes;
    setup.settings = changes(before, s.config);
    setup.project = Project::adopt(std::move(out.model), out.name, out.plates);
    if (params) {
        auto calibration = std::make_shared<ProjectCalibration>();
        calibration->params = *params;
        calibration->is_bbl_machine = is_bbl;
        setup.project->set_calibration(calibration);
    }
    return setup;
}

} // namespace orca::engine
