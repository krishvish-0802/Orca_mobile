// orca_slice_cli --arrange-check: Arrange's no-overlap promise, checked on a device.
#pragma once

#include <string>

namespace orca::cli {

// Loads the model, splits its first object into its pieces, arranges the plate as the app's
// Arrange does, and checks that no two pieces' outlines from above touch. Prints a JSON
// summary; returns the process exit code (0 when none overlap).
int run_arrange_check(const std::string& model_path);

} // namespace orca::cli
