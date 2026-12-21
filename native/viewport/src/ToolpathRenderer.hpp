#pragma once

#include <Eigen/Core>

#include <array>
#include <cstddef>
#include <memory>
#include <optional>

namespace libvgcode {
class Viewer;
struct GCodeInputData;
}

namespace orca::viewport {

enum class ToolpathColoring : int;
struct ToolpathPoint;

// Draws sliced toolpaths with libvgcode, OrcaSlicer's own G-code renderer.
// Every method runs on the GL thread.
class ToolpathRenderer {
public:
    ToolpathRenderer();
    ~ToolpathRenderer();

    // A new GL context: whatever was uploaded died with the old one.
    void on_context_created();

    // Uploads toolpaths, replacing any shown. Returns false if the GPU setup failed.
    bool load(const libvgcode::GCodeInputData& toolpaths);
    void release();
    bool loaded() const { return m_loaded; }

    std::size_t layer_count() const;
    // Shows layers first..last (0-based, inclusive), clamped to what exists.
    void set_layer_range(std::size_t first, std::size_t last);
    void set_coloring(ToolpathColoring coloring);
    // Draws the lighter set while the camera moves: the outside of the print only.
    void set_reduced_detail(bool reduced);

    // How far through the top shown layer's moves the print has got, 0..1: the moves after
    // it are hidden and the layers below go grey, as with the desktop's move slider. 1 (or
    // more) shows the whole layer. Set after the layer range, which resets it.
    void set_move_fraction(float fraction);
    // The move the shown print ends at, while the move position is short of the layer's end.
    std::optional<ToolpathPoint> current_move() const;
    // The shown extrusion under a screen point: the nearest one covering it, else the
    // closest within reach. Walks every shown move, so it's for a tap, not every frame.
    std::optional<ToolpathPoint> pick(float x_px, float y_px, const Eigen::Matrix4f& view,
                                      const Eigen::Matrix4f& projection, int width_px, int height_px) const;

    // Bounds of the extrusions, mm.
    std::array<Eigen::Vector3f, 2> bounds() const;

    void render(const Eigen::Matrix4f& view, const Eigen::Matrix4f& projection);

private:
    bool ensure_initialized();
    ToolpathPoint point_at(std::size_t vertex, const Eigen::Vector3f& position) const;

    std::unique_ptr<libvgcode::Viewer> m_viewer;
    bool m_initialized = false;
    bool m_loaded = false;
    // The move position last applied, 0..1; at 1 the whole layer is shown.
    float m_move_fraction = 1.0f;
};

} // namespace orca::viewport
