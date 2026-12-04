#pragma once

#include "libslic3r/GCode/ThumbnailData.hpp"

namespace Slic3r {
class DynamicPrintConfig;
class Model;
} // namespace Slic3r

namespace orca::engine {

// The plate pictures written into the G-code (the printer shows them), drawn as
// desktop OrcaSlicer's GLCanvas3D::render_thumbnail_internal draws them: the
// printable model parts in their filaments' colours, from the iso view (45°
// down, 45° around), fitted to the parts, lit as its gouraud_light shader, on a
// transparent background. Drawn on the CPU (slicing has no GL context), each at
// twice the size and averaged down to smooth the edges. Rows run bottom to top,
// as glReadPixels gives them and libslic3r's encoders expect.
Slic3r::ThumbnailsList render_thumbnails(const Slic3r::Model& model, const Slic3r::DynamicPrintConfig& config,
                                         const Slic3r::ThumbnailsParams& params);

} // namespace orca::engine
