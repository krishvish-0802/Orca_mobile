#pragma once

// Calibration tests, as desktop OrcaSlicer's Calibration menu sets them up
// (Plater::calib_pa, calib_flowrate, calib_temp, calib_max_vol_speed,
// calib_retraction, calib_VFA, calib_input_shaping_freq/_damp and
// Calib_Cornering in src/slic3r/GUI/Plater.cpp): the test model from
// resources/calib, the settings each test changes (on the presets, which the
// app shows as unsaved changes, and on the test objects), and the parameters
// the G-code generator reads while it writes the test (Print::set_calib_params).

#include <map>
#include <memory>
#include <optional>
#include <string>
#include <vector>

#include "libslic3r/calib.hpp"
#include "orca_engine/PresetCatalog.hpp"

namespace orca::engine {

class Project;

// What a calibration test needs at slicing time, kept with its project.
struct ProjectCalibration {
    Slic3r::Calib_Params params;
    // The pressure advance pattern test: its lines are G-code the pattern writes per layer.
    std::shared_ptr<const Slic3r::CalibPressureAdvancePattern> pa_pattern;
    bool is_bbl_machine = false;
};

enum class CalibrationTest {
    PaLine,
    PaPattern,
    PaTower,
    FlowRate,
    TemperatureTower,
    MaxVolumetricSpeed,
    Vfa,
    Retraction,
    InputShapingFrequency,
    InputShapingDamping,
    Cornering,
};

struct CalibrationRequest {
    CalibrationTest test = CalibrationTest::TemperatureTower;
    // As the desktop's calibration dialogs fill Calib_Params.
    double start = 0.0, end = 1.0, step = 0.1;
    bool print_numbers = false;
    std::vector<double> speeds;
    std::vector<double> accelerations;
    double freq_start_x = 0.0, freq_end_x = 1.0, freq_start_y = 0.0, freq_end_y = 1.0;
    int test_model = 0;
    std::string shaper_type;
    double vfa_layer_height = 0.0;
    bool nozzle_based_resize = true;
    // VFA: when the end speed is beyond the filament's max volumetric speed, lower
    // the layer height (or, failing that, the end speed) to reach it.
    bool auto_adjust = true;
    // Flow rate: pass 1 or 2; linear is "Orca YOLO" (pass 2 its perfectionist version).
    int pass = 1;
    bool linear = false;
    // The top surface pattern the flow test prints (an InfillPattern key, e.g. "monotonic").
    std::string top_pattern = "monotonic";
    // 0-based filament the test prints with.
    int filament = 0;

    std::optional<PresetSelection> presets;
    std::map<std::string, std::string> overrides;
};

struct CalibrationSetup {
    std::unique_ptr<Project> project;
    // The presets' settings the test changes: key to the value as the app stores
    // a change (the whole option, serialized as in profiles).
    std::map<std::string, std::string> settings;
    // The desktop's name for the test project ("Pressure Advance Test").
    std::string name;
    // What the desktop tells the user while setting it up (a default speed it chose).
    std::vector<std::string> notes;
};

// Builds the test. Throws std::invalid_argument for parameters the desktop's
// dialogs refuse, std::runtime_error when the test model can't be read.
CalibrationSetup make_calibration(const CalibrationRequest& request, PresetCatalog* catalog);

// The test's name as the app passes it ("pa_line", "temperature_tower", ...); nullopt for an unknown one.
// What the desktop's calibration dialogs read from the edited presets to offer
// their fields: the firmware, whether it corners by junction deviation, its input
// shapers, and the temperature range to start the tower with.
struct CalibrationPrinter {
    std::string gcode_flavor;
    bool junction_deviation = false;
    // RepRapFirmware shapes both axes as one: one frequency range.
    bool one_frequency_range = false;
    std::vector<std::string> shaper_types;
    int temperature_start = 230;
    int temperature_end = 190;
};

// The values of [keys] for filament [filament] (a vector's value at that filament, or
// its first for a printer setting), serialized; a key the config lacks is left out.
std::map<std::string, std::string> calibration_values(const std::optional<PresetSelection>& presets,
                                                      const std::map<std::string, std::string>& overrides, int filament,
                                                      const std::vector<std::string>& keys, PresetCatalog* catalog);

// A calibration result: each of [values] (one value, as typed) set as the desktop's
// set_config_values sets it (a filament setting for [filament] only, every value of
// another vector), returned as the changes to store.
std::map<std::string, std::string> calibration_apply(const std::optional<PresetSelection>& presets,
                                                     const std::map<std::string, std::string>& overrides, int filament,
                                                     const std::map<std::string, std::string>& values, PresetCatalog* catalog);

CalibrationPrinter calibration_printer(const std::optional<PresetSelection>& presets, const std::map<std::string, std::string>& overrides,
                                       int filament, PresetCatalog* catalog);

std::optional<CalibrationTest> calibration_test(const std::string& name);

} // namespace orca::engine
