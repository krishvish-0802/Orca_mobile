#include "orca_viewport/Viewport.hpp"

#include <GLES3/gl3.h>
#include <android/log.h>

#include <algorithm>
#include <chrono>
#include <iterator>
#include <cmath>
#include <memory>
#include <limits>
#include <map>
#include <mutex>
#include <optional>
#include <string>

#include "BedGeometry.hpp"
#include "Camera.hpp"
#include "GlProgram.hpp"
#include "Picking.hpp"
#include "Shaders.hpp"
#include "ToolpathRenderer.hpp"

namespace orca::viewport {

namespace {
// The showcase's timeline, seconds: printing, then standing until the fade, which takes this long.
constexpr float kShowcasePrint = 6.5f;
constexpr float kShowcaseFadeAt = 9.0f;
constexpr float kShowcaseFade = 0.8f;
// The turntable's speed, radians a second.
constexpr float kShowcaseSpin = 0.16f;

constexpr const char* kLogTag = "OrcaViewport";

// Vertex arrays for one batch of geometry: positions, optional normals.
class GpuBatch {
public:
    void upload(const std::vector<float>& positions, const std::vector<float>* normals)
    {
        release();
        m_count = static_cast<GLsizei>(positions.size() / 3);
        if (m_count == 0)
            return;
        glGenVertexArrays(1, &m_vao);
        glBindVertexArray(m_vao);
        m_buffers[0] = make_buffer(positions, 0);
        if (normals != nullptr && normals->size() == positions.size())
            m_buffers[1] = make_buffer(*normals, 1);
        glBindVertexArray(0);
    }

    void draw(GLenum mode) const
    {
        if (m_count == 0)
            return;
        glBindVertexArray(m_vao);
        glDrawArrays(mode, 0, m_count);
        glBindVertexArray(0);
    }

    // Vertices first .. first + count.
    void draw(GLenum mode, GLint first, GLsizei count) const
    {
        if (m_count == 0 || count <= 0 || first >= m_count)
            return;
        glBindVertexArray(m_vao);
        glDrawArrays(mode, first, std::min(count, m_count - first));
        glBindVertexArray(0);
    }

    void release()
    {
        if (m_vao != 0)
            glDeleteVertexArrays(1, &m_vao);
        for (GLuint& buffer : m_buffers)
            if (buffer != 0)
                glDeleteBuffers(1, &buffer);
        abandon();
    }

    // Forgets GL names after the context was lost (they died with it).
    void abandon()
    {
        m_vao = 0;
        m_buffers[0] = m_buffers[1] = 0;
        m_count = 0;
    }

private:
    static GLuint make_buffer(const std::vector<float>& data, GLuint attribute)
    {
        GLuint buffer = 0;
        glGenBuffers(1, &buffer);
        glBindBuffer(GL_ARRAY_BUFFER, buffer);
        glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(data.size() * sizeof(float)), data.data(), GL_STATIC_DRAW);
        glEnableVertexAttribArray(attribute);
        glVertexAttribPointer(attribute, 3, GL_FLOAT, GL_FALSE, 0, nullptr);
        return buffer;
    }

    GLuint m_vao = 0;
    GLuint m_buffers[2] = {0, 0};
    GLsizei m_count = 0;
};

struct Color {
    float r, g, b, a;
};
// The build area's colours, by day and by night: the backdrop's top and
// bottom, the floor grid round the bed, and the plate: a dark textured PEI
// sheet (its grain, its lines, its steel edge).
struct Scene {
    Color sky_top, sky_bottom, floor, plate, plate_line, plate_edge;
};
constexpr Scene kDayScene{
    {0.95f, 0.96f, 0.97f, 1.0f}, {0.82f, 0.85f, 0.88f, 1.0f}, {0.55f, 0.58f, 0.62f, 0.35f},
    {0.16f, 0.17f, 0.19f, 1.0f}, {0.34f, 0.36f, 0.40f, 1.0f}, {0.62f, 0.64f, 0.67f, 1.0f},
};
constexpr Scene kNightScene{
    {0.11f, 0.12f, 0.14f, 1.0f}, {0.03f, 0.035f, 0.045f, 1.0f}, {0.45f, 0.48f, 0.52f, 0.22f},
    {0.19f, 0.20f, 0.22f, 1.0f}, {0.38f, 0.40f, 0.44f, 1.0f}, {0.42f, 0.44f, 0.47f, 1.0f},
};
// Seen from under the bed, the plate is glass with a slight tint of its colour.
constexpr float kPlateSeenFromBelow = 0.14f;
constexpr Color kModel{0.00f, 0.55f, 0.55f, 1.0f};
constexpr Color kSelected{0.95f, 0.55f, 0.10f, 1.0f};
// Volumes that are not printed themselves, drawn see-through (desktop colors, roughly).
constexpr Color kModifier{0.95f, 0.80f, 0.20f, 0.45f};
constexpr Color kNegative{0.25f, 0.25f, 0.28f, 0.50f};
constexpr Color kEnforcer{0.20f, 0.80f, 0.30f, 0.45f};
constexpr Color kBlocker{0.90f, 0.25f, 0.25f, 0.45f};
constexpr Color kSeam{0.65f, 0.35f, 0.90f, 0.45f};
constexpr Color kHighlightedVolume{0.30f, 0.60f, 1.00f, 0.75f};
constexpr Color kDiscarded{0.62f, 0.64f, 0.66f, 1.0f};

const Color& volume_color(VolumeKind kind)
{
    switch (kind) {
    case VolumeKind::ParameterModifier: return kModifier;
    case VolumeKind::NegativeVolume: return kNegative;
    case VolumeKind::SupportEnforcer: return kEnforcer;
    case VolumeKind::SupportBlocker: return kBlocker;
    case VolumeKind::SeamCenter:
    case VolumeKind::SeamLeft:
    case VolumeKind::SeamRight:
    case VolumeKind::SeamEnforced:
    case VolumeKind::SeamBlocked:
    case VolumeKind::SeamNeutral: return kSeam;
    case VolumeKind::PaintedModifier: return kModifier;
    case VolumeKind::ModelPart: break;
    }
    return kModel;
}

Eigen::Matrix4f to_matrix(const std::array<float, 16>& m)
{
    return Eigen::Map<const Eigen::Matrix4f>(m.data());   // column-major, like Eigen
}

// One volume of a shown instance: its triangles, where it sits in the object,
// and their bounds in its own coordinates.
struct PieceState {
    MeshPiece piece;
    Eigen::Matrix4f transform;   // volume to object
    Eigen::AlignedBox3f box;
};

// A part with what the viewport derives from it.
struct PartState {
    Part part;
    Eigen::Matrix4f transform;   // object to world
    std::vector<PieceState> pieces;
};

// An instance's volumes; a mesh without pieces is one model part.
std::vector<PieceState> pieces_of(const PartMesh& mesh)
{
    std::vector<MeshPiece> pieces = mesh.pieces;
    if (pieces.empty())
        pieces.push_back({0, VolumeKind::ModelPart, 0, mesh.positions.size() / 9});
    std::vector<PieceState> states;
    states.reserve(pieces.size());
    for (const MeshPiece& piece : pieces)
        states.push_back({piece, to_matrix(piece.transform), bounds_of(mesh, piece.first_triangle, piece.triangle_count)});
    return states;
}

} // namespace

struct Viewport::Impl {
    mutable std::mutex mutex;
    Camera camera;

    // --- scene, guarded by `mutex` ---
    std::optional<Bed> pending_bed;
    BedGeometry bed_geometry;
    bool has_bed = false;
    std::vector<PartState> parts;
    std::optional<PartRef> selection;
    std::vector<PartRef> group;
    std::optional<int> highlighted_volume;
    bool framed = false;
    // The next parts shown are framed (another plate); otherwise edits keep the camera.
    bool frame_next_parts = false;
    std::map<std::pair<int, int>, std::shared_ptr<const PaintOverlayMesh>> paint_overlays;
    // Model parts drawn as other triangles, by (object, volume).
    std::map<std::pair<int, int>, std::shared_ptr<const PaintOverlayMesh>> volume_previews;
    std::vector<std::array<float, 4>> paint_palette;
    std::vector<std::array<float, 4>> filament_colours;
    std::shared_ptr<const Overlay> overlay;
    std::shared_ptr<const Overlay> scene_overlay;
    std::optional<CutView> cut_view;
    bool dark = false;
    // The part of the view not covered by menus: left, top, right, bottom px.
    float focus[4] = {0, 0, 0, 0};
    // The showcase: on, since when, and the last frame (for the turntable).
    bool showcase = false;
    // The surface's size, once known.
    int surface_width = 0;
    int surface_height = 0;
    std::chrono::steady_clock::time_point showcase_start;
    std::chrono::steady_clock::time_point showcase_last;

    // Toolpaths: the shown data (kept for context loss) and whether it needs uploading.
    std::shared_ptr<const libvgcode::GCodeInputData> toolpaths;
    bool toolpaths_dirty = false;
    bool toolpaths_restoring = false;
    std::array<std::size_t, 2> layer_range{0, static_cast<std::size_t>(-1)};
    ToolpathColoring coloring = ToolpathColoring::FeatureType;
    bool toolpath_view_dirty = false;
    // The move slider (0..1 of the top layer) and the move it ends at, for the app.
    float move_position = 1.0f;
    std::optional<ToolpathPoint> current_move;
    bool current_move_changed = false;
    // Where a tapped toolpath was hit, marked until the view changes.
    std::optional<Eigen::Vector3f> toolpath_pick;
    bool camera_moving = false;
    bool has_toolpaths = false;
    Eigen::Vector3f toolpaths_min{0, 0, 0};
    Eigen::Vector3f toolpaths_max{0, 0, 0};

    // --- GL state, touched only on the GL thread ---
    GlProgram lit_program;
    GlProgram part_program;
    GlProgram line_program;
    GlProgram sky_program;
    GlProgram plate_program;
    GlProgram fade_program;
    GLuint sky_vao = 0;
    GpuBatch plate, grid, outline, floor, edge;
    // The nozzle marker over the toolpaths, rebuilt each frame it's shown (it keeps its size on screen).
    GpuBatch marker;
    // One vertex array per part mesh, shared by the instances that use it.
    std::map<const PartMesh*, GpuBatch> part_batches;
    std::map<const PaintOverlayMesh*, GpuBatch> paint_batches;
    // The overlays shown and their vertex arrays, one per shape: the tool's,
    // and the scene's own (the prime tower).
    struct OverlaySlot {
        const Overlay* uploaded = nullptr;
        std::vector<GpuBatch> batches;
    };
    OverlaySlot tool_slot;
    OverlaySlot scene_slot;
    ToolpathRenderer toolpath_renderer;
    bool gl_ready = false;

    Eigen::AlignedBox3f parts_box_locked() const
    {
        Eigen::AlignedBox3f box;
        for (const PartState& state : parts)
            for (const PieceState& piece : state.pieces) {
                if (piece.box.isEmpty())
                    continue;
                const Eigen::Matrix4f placed = state.transform * piece.transform;
                for (int corner = 0; corner < 8; ++corner) {
                    const Eigen::Vector3f c = piece.box.corner(static_cast<Eigen::AlignedBox3f::CornerType>(corner));
                    box.extend((placed * c.homogeneous()).head<3>());
                }
            }
        return box;
    }

    void frame_scene_locked()
    {
        // The whole plate, and whatever stands on it or off it: zooming in is the user's to do.
        Eigen::AlignedBox3f box = parts_box_locked();
        if (has_bed) {
            box.extend(Eigen::Vector3f(bed_geometry.min_x, bed_geometry.min_y, 0.0f));
            box.extend(Eigen::Vector3f(bed_geometry.max_x, bed_geometry.max_y, 0.0f));
        }
        if (has_toolpaths) {
            box.extend(toolpaths_min);
            box.extend(toolpaths_max);
        }
        if (!box.isEmpty())
            camera.frame(box.center(), box.diagonal().norm() * 0.5f);
        framed = !box.isEmpty();
    }

    // GL thread: a nozzle over `tip`, a cone pointing down at it, the same size on screen
    // however near: drawn over everything, so it can't hide inside the print.
    void draw_marker(const Eigen::Vector3f& tip, const Eigen::Matrix4f& view_proj, const Eigen::Matrix4f& projection,
                     const Eigen::Vector3f& eye)
    {
        const Eigen::Vector4f clip = view_proj * Eigen::Vector4f(tip.x(), tip.y(), tip.z(), 1.0f);
        const float w = clip.w();
        const float px_per_mm = 0.5f * static_cast<float>(std::max(surface_height, 1)) * projection(1, 1);
        if (w <= 1e-4f || px_per_mm <= 0.0f)
            return;
        const float mm_per_px = w / px_per_mm;
        const float height = 26.0f * mm_per_px;
        const float radius = 9.0f * mm_per_px;
        constexpr int kSides = 20;
        std::vector<float> positions, normals;
        positions.reserve(kSides * 18);
        normals.reserve(kSides * 18);
        const auto push = [&](const Eigen::Vector3f& p, const Eigen::Vector3f& n) {
            positions.insert(positions.end(), {p.x(), p.y(), p.z()});
            normals.insert(normals.end(), {n.x(), n.y(), n.z()});
        };
        const Eigen::Vector3f top = tip + Eigen::Vector3f(0, 0, height);
        for (int i = 0; i < kSides; ++i) {
            const float a0 = 6.2831853f * static_cast<float>(i) / kSides;
            const float a1 = 6.2831853f * static_cast<float>(i + 1) / kSides;
            const Eigen::Vector3f r0(std::cos(a0), std::sin(a0), 0), r1(std::cos(a1), std::sin(a1), 0);
            const Eigen::Vector3f p0 = top + r0 * radius, p1 = top + r1 * radius;
            // The side, its normal leaning out and down; then the lid.
            const Eigen::Vector3f n = ((r0 + r1).normalized() * height + Eigen::Vector3f(0, 0, -radius)).normalized();
            push(tip, n);
            push(p0, n);
            push(p1, n);
            push(top, Eigen::Vector3f::UnitZ());
            push(p1, Eigen::Vector3f::UnitZ());
            push(p0, Eigen::Vector3f::UnitZ());
        }
        marker.upload(positions, &normals);
        glDisable(GL_DEPTH_TEST);
        lit_program.use();
        glUniformMatrix4fv(lit_program.uniform("u_mvp"), 1, GL_FALSE, view_proj.data());
        glUniform3f(lit_program.uniform("u_eye"), eye.x(), eye.y(), eye.z());
        glUniform4f(lit_program.uniform("u_color"), kSelected.r, kSelected.g, kSelected.b, 1.0f);
        marker.draw(GL_TRIANGLES);
        glEnable(GL_DEPTH_TEST);
    }

    // GL thread: vertex arrays for exactly the meshes the parts use.
    void sync_paint_batches(const std::vector<std::shared_ptr<const PaintOverlayMesh>>& shown)
    {
        std::map<const PaintOverlayMesh*, GpuBatch> next;
        for (const auto& overlay : shown) {
            const PaintOverlayMesh* mesh = overlay.get();
            if (mesh == nullptr || next.count(mesh) != 0)
                continue;
            auto existing = paint_batches.find(mesh);
            if (existing != paint_batches.end()) {
                next.emplace(mesh, existing->second);
                existing->second.abandon();
            } else {
                next[mesh].upload(mesh->positions, nullptr);
            }
        }
        for (auto& [mesh, batch] : paint_batches)
            batch.release();
        paint_batches = std::move(next);
    }

    // GL thread: opaque shapes first, then see-through ones, then those on top.
    void draw_overlay(const Overlay& shown, OverlaySlot& slot, const Eigen::Matrix4f& view_proj, const Eigen::Vector3f& eye)
    {
        std::vector<GpuBatch>& overlay_batches = slot.batches;
        const Eigen::Matrix4f identity = Eigen::Matrix4f::Identity();
        for (int pass = 0; pass < 3; ++pass) {
            for (std::size_t i = 0; i < shown.shapes.size() && i < overlay_batches.size(); ++i) {
                const Overlay::Shape& shape = shown.shapes[i];
                const bool see_through = shape.color[3] < 1.0f;
                const int shape_pass = shape.on_top ? 2 : see_through ? 1 : 0;
                if (shape_pass != pass)
                    continue;
                if (see_through) {
                    glEnable(GL_BLEND);
                    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
                    glDepthMask(GL_FALSE);
                }
                if (shape.on_top)
                    glDisable(GL_DEPTH_TEST);
                if (shape.lines) {
                    line_program.use();
                    glUniformMatrix4fv(line_program.uniform("u_mvp"), 1, GL_FALSE, view_proj.data());
                    glUniform4f(line_program.uniform("u_color"), shape.color[0], shape.color[1], shape.color[2], shape.color[3]);
                    glLineWidth(shape.line_width);
                    // Lines on a surface: pulled slightly toward the camera so they win the depth test.
                    glDepthRangef(0.0f, 0.99995f);
                    overlay_batches[i].draw(GL_LINES);
                    glDepthRangef(0.0f, 1.0f);
                    glLineWidth(1.0f);
                } else {
                    part_program.use();
                    glUniformMatrix4fv(part_program.uniform("u_view_proj"), 1, GL_FALSE, view_proj.data());
                    glUniformMatrix4fv(part_program.uniform("u_model"), 1, GL_FALSE, identity.data());
                    glUniform3f(part_program.uniform("u_eye"), eye.x(), eye.y(), eye.z());
                    glUniform4f(part_program.uniform("u_plane"), 0.0f, 0.0f, 0.0f, 0.0f);
                    glUniform1f(part_program.uniform("u_clip_above"), 0.0f);
                    glUniform1f(part_program.uniform("u_reveal"), -1.0f);
                    glUniform1f(part_program.uniform("u_fade"), 1.0f);
                    glUniform4f(part_program.uniform("u_color"), shape.color[0], shape.color[1], shape.color[2], shape.color[3]);
                    // Lies on the model's surfaces (a section on a cut face): pulled toward the camera.
                    glEnable(GL_POLYGON_OFFSET_FILL);
                    glPolygonOffset(-1.0f, -2.0f);
                    overlay_batches[i].draw(GL_TRIANGLES);
                    glDisable(GL_POLYGON_OFFSET_FILL);
                }
                if (shape.on_top)
                    glEnable(GL_DEPTH_TEST);
                if (see_through) {
                    glDepthMask(GL_TRUE);
                    glDisable(GL_BLEND);
                }
            }
        }
    }

    void sync_overlay(const std::shared_ptr<const Overlay>& shown, OverlaySlot& slot)
    {
        if (shown.get() == slot.uploaded && slot.batches.size() == (shown ? shown->shapes.size() : 0))
            return;
        for (GpuBatch& batch : slot.batches)
            batch.release();
        slot.batches.clear();
        slot.uploaded = shown.get();
        if (!shown)
            return;
        slot.batches.resize(shown->shapes.size());
        for (std::size_t i = 0; i < shown->shapes.size(); ++i)
            slot.batches[i].upload(shown->shapes[i].positions, nullptr);
    }

    void sync_part_batches(const std::vector<PartState>& shown)
    {
        std::map<const PartMesh*, GpuBatch> next;
        for (const PartState& state : shown) {
            const PartMesh* mesh = state.part.mesh.get();
            if (mesh == nullptr || next.count(mesh) != 0)
                continue;
            auto existing = part_batches.find(mesh);
            if (existing != part_batches.end()) {
                next.emplace(mesh, existing->second);
                existing->second.abandon();   // ownership moved to `next`
            } else {
                next[mesh].upload(mesh->positions, nullptr);
            }
        }
        for (auto& [mesh, batch] : part_batches)
            batch.release();
        part_batches = std::move(next);
    }
};

Viewport::Viewport() : m_impl(std::make_unique<Impl>()) {}
Viewport::~Viewport() = default;

void Viewport::on_surface_created()
{
    Impl& d = *m_impl;
    // A new context: earlier GL names belong to the lost one. The toolpath
    // renderer goes first, while nothing of ours exists in the new context yet.
    d.toolpath_renderer.on_context_created();
    d.lit_program.abandon();
    d.part_program.abandon();
    d.line_program.abandon();
    d.sky_program.abandon();
    d.plate_program.abandon();
    d.fade_program.abandon();
    d.sky_vao = 0;
    d.plate.abandon();
    d.edge.abandon();
    d.grid.abandon();
    d.outline.abandon();
    d.floor.abandon();
    d.marker.abandon();
    for (auto& [mesh, batch] : d.part_batches)
        batch.abandon();
    d.part_batches.clear();   // re-uploaded at the next frame
    for (auto& [mesh, batch] : d.paint_batches)
        batch.abandon();
    d.paint_batches.clear();
    for (Impl::OverlaySlot* slot : {&d.tool_slot, &d.scene_slot}) {
        for (GpuBatch& batch : slot->batches)
            batch.abandon();
        slot->batches.clear();
        slot->uploaded = nullptr;
    }

    std::string error;
    d.gl_ready = d.lit_program.build(shaders::kLitVertex, shaders::kLitFragment, error) &&
                 d.part_program.build(shaders::kPartVertex, shaders::kPartFragment, error) &&
                 d.line_program.build(shaders::kLineVertex, shaders::kLineFragment, error) &&
                 d.sky_program.build(shaders::kSkyVertex, shaders::kSkyFragment, error) &&
                 d.plate_program.build(shaders::kPlateVertex, shaders::kPlateFragment, error) &&
                 d.fade_program.build(shaders::kFadeLineVertex, shaders::kFadeLineFragment, error);
    // The backdrop needs no vertex data, but a vertex array of its own to draw with.
    glGenVertexArrays(1, &d.sky_vao);
    if (!d.gl_ready)
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Shader setup failed: %s", error.c_str());

    std::lock_guard<std::mutex> lock(d.mutex);
    if (d.has_bed && !d.pending_bed) {
        // The geometry is kept; an empty Bed re-uploads it in draw().
        d.pending_bed.emplace();
    }
    if (d.toolpaths) {
        d.toolpaths_restoring = !d.toolpaths_dirty;
        d.toolpaths_dirty = true;
    }
    d.has_toolpaths = false;
}

void Viewport::on_surface_changed(int width_px, int height_px)
{
    glViewport(0, 0, width_px, height_px);
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    // A new size frames the scene again: anything framed before the surface had its size
    // (parts arriving first, as when returning to a screen) was framed for the wrong one.
    if (width_px != m_impl->surface_width || height_px != m_impl->surface_height) {
        m_impl->surface_width = width_px;
        m_impl->surface_height = height_px;
        m_impl->framed = false;
    }
    m_impl->camera.set_viewport(width_px, height_px);
}

void Viewport::draw()
{
    Impl& d = *m_impl;
    Camera camera;
    std::vector<PartState> parts;
    std::optional<PartRef> selection;
    std::vector<PartRef> group;
    std::optional<int> highlighted_volume;
    std::map<std::pair<int, int>, std::shared_ptr<const PaintOverlayMesh>> paint_overlays;
    std::map<std::pair<int, int>, std::shared_ptr<const PaintOverlayMesh>> volume_previews;
    std::vector<std::array<float, 4>> paint_palette;
    std::vector<std::array<float, 4>> filament_colours;
    std::shared_ptr<const Overlay> overlay;
    std::shared_ptr<const Overlay> scene_overlay;
    std::optional<CutView> cut_view;
    bool show_toolpaths = false;
    std::optional<Eigen::Vector3f> marker;
    bool camera_moving = false;
    bool dark = false;
    // The showcase: the height printed so far (none: below zero) and how opaque the parts are.
    float reveal = -1.0f;
    float fade = 1.0f;
    {
        std::lock_guard<std::mutex> lock(d.mutex);
        if (d.pending_bed) {
            if (!d.pending_bed->outline.empty()) {
                d.bed_geometry = build_bed_geometry(*d.pending_bed);
                d.has_bed = !d.bed_geometry.plate_positions.empty();
            }
            d.plate.upload(d.bed_geometry.plate_positions, &d.bed_geometry.plate_normals);
            d.edge.upload(d.bed_geometry.edge_positions, &d.bed_geometry.edge_normals);
            d.grid.upload(d.bed_geometry.grid_lines, nullptr);
            d.outline.upload(d.bed_geometry.outline_lines, nullptr);
            d.floor.upload(d.bed_geometry.floor_lines, nullptr);
            d.pending_bed.reset();
        }
        if (d.toolpaths_dirty) {
            d.toolpaths_dirty = false;
            d.has_toolpaths = false;
            if (d.toolpaths && d.gl_ready && d.toolpath_renderer.load(*d.toolpaths)) {
                const auto bounds = d.toolpath_renderer.bounds();
                d.toolpaths_min = bounds[0];
                d.toolpaths_max = bounds[1];
                d.has_toolpaths = true;
                d.toolpath_view_dirty = true;
                d.move_position = 1.0f;
            } else {
                d.toolpath_renderer.release();
            }
            d.toolpath_pick.reset();
            if (d.current_move) {
                d.current_move.reset();
                d.current_move_changed = true;
            }
            if (!d.toolpaths_restoring)
                d.frame_scene_locked();
            d.toolpaths_restoring = false;
        }
        if (d.toolpath_view_dirty && d.has_toolpaths) {
            d.toolpath_renderer.set_coloring(d.coloring);
            d.toolpath_renderer.set_layer_range(d.layer_range[0], d.layer_range[1]);
            // After the layers, which reset it.
            d.toolpath_renderer.set_move_fraction(d.move_position);
            d.current_move = d.toolpath_renderer.current_move();
            d.current_move_changed = true;
            d.toolpath_view_dirty = false;
        }
        if (!d.framed)
            d.frame_scene_locked();
        if (d.showcase) {
            // The parts printing up to the top of the tallest, standing, then fading; the
            // camera turning on all the while.
            const auto now = std::chrono::steady_clock::now();
            const float t = std::chrono::duration<float>(now - d.showcase_start).count();
            d.camera.spin(std::chrono::duration<float>(now - d.showcase_last).count() * kShowcaseSpin);
            d.showcase_last = now;
            const Eigen::AlignedBox3f box = d.parts_box_locked();
            if (!box.isEmpty()) {
                const float printed = std::min(t / kShowcasePrint, 1.0f);
                // Done: the glowing layer goes above everything.
                reveal = printed < 1.0f ? std::max(box.min().z(), 0.0f) + (box.max().z() - std::max(box.min().z(), 0.0f)) * printed
                                        : box.max().z() + 10.0f;
                fade = t < kShowcaseFadeAt ? 1.0f : std::max(0.0f, 1.0f - (t - kShowcaseFadeAt) / kShowcaseFade);
            }
        }
        camera = d.camera;
        parts = d.parts;
        selection = d.selection;
        group = d.group;
        highlighted_volume = d.highlighted_volume;
        paint_overlays = d.paint_overlays;
        volume_previews = d.volume_previews;
        paint_palette = d.paint_palette;
        filament_colours = d.filament_colours;
        overlay = d.overlay;
        scene_overlay = d.scene_overlay;
        cut_view = d.cut_view;
        show_toolpaths = d.has_toolpaths;
        if (d.toolpath_pick)
            marker = d.toolpath_pick;
        else if (d.current_move)
            marker = Eigen::Vector3f(d.current_move->position[0], d.current_move->position[1], d.current_move->position[2]);
        camera_moving = d.camera_moving;
        dark = d.dark;
    }

    glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
    if (!d.gl_ready)
        return;
    const Scene& scene = dark ? kNightScene : kDayScene;
    // The backdrop, behind everything.
    glDisable(GL_DEPTH_TEST);
    glDepthMask(GL_FALSE);
    d.sky_program.use();
    glUniform3f(d.sky_program.uniform("u_top"), scene.sky_top.r, scene.sky_top.g, scene.sky_top.b);
    glUniform3f(d.sky_program.uniform("u_bottom"), scene.sky_bottom.r, scene.sky_bottom.g, scene.sky_bottom.b);
    glBindVertexArray(d.sky_vao);
    glDrawArrays(GL_TRIANGLES, 0, 3);
    glBindVertexArray(0);
    glDepthMask(GL_TRUE);
    d.sync_part_batches(parts);
    {
        std::vector<std::shared_ptr<const PaintOverlayMesh>> meshes;
        for (const auto& [key, mesh] : paint_overlays)
            meshes.push_back(mesh);
        for (const auto& [key, mesh] : volume_previews)
            meshes.push_back(mesh);
        d.sync_paint_batches(meshes);
    }
    d.sync_overlay(overlay, d.tool_slot);
    d.sync_overlay(scene_overlay, d.scene_slot);
    glEnable(GL_DEPTH_TEST);
    glDisable(GL_CULL_FACE);

    const Eigen::Matrix4f view = camera.view();
    const Eigen::Matrix4f projection = camera.projection();
    const Eigen::Matrix4f view_proj = projection * view;
    const Eigen::Vector3f eye = camera.eye();

    // From under the bed the plate turns to tinted glass, drawn last over what's
    // above it, so the first layer and the model's underside show through.
    const bool below_bed = eye.z() < 0.0f;
    const auto draw_plate = [&](float alpha) {
        const bool see_through = alpha < 1.0f;
        if (see_through) {
            glEnable(GL_BLEND);
            glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
            glDepthMask(GL_FALSE);
        }
        d.lit_program.use();
        glUniformMatrix4fv(d.lit_program.uniform("u_mvp"), 1, GL_FALSE, view_proj.data());
        glUniform3f(d.lit_program.uniform("u_eye"), eye.x(), eye.y(), eye.z());
        glUniform4f(d.lit_program.uniform("u_color"), scene.plate_edge.r, scene.plate_edge.g, scene.plate_edge.b, alpha);
        d.edge.draw(GL_TRIANGLES);
        d.plate_program.use();
        glUniformMatrix4fv(d.plate_program.uniform("u_mvp"), 1, GL_FALSE, view_proj.data());
        glUniform3f(d.plate_program.uniform("u_eye"), eye.x(), eye.y(), eye.z());
        glUniform3f(d.plate_program.uniform("u_base"), scene.plate.r, scene.plate.g, scene.plate.b);
        glUniform3f(d.plate_program.uniform("u_line"), scene.plate_line.r, scene.plate_line.g, scene.plate_line.b);
        glUniform4f(d.plate_program.uniform("u_bounds"), d.bed_geometry.min_x, d.bed_geometry.min_y,
                    d.bed_geometry.max_x, d.bed_geometry.max_y);
        glUniform1f(d.plate_program.uniform("u_alpha"), alpha);
        d.plate.draw(GL_TRIANGLES);
        if (see_through) {
            glDepthMask(GL_TRUE);
            glDisable(GL_BLEND);
        }
    };

    // The floor: a grid fading out round the bed, just a sense of ground.
    glEnable(GL_BLEND);
    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
    glDepthMask(GL_FALSE);
    d.fade_program.use();
    glUniformMatrix4fv(d.fade_program.uniform("u_mvp"), 1, GL_FALSE, view_proj.data());
    glUniform4f(d.fade_program.uniform("u_color"), scene.floor.r, scene.floor.g, scene.floor.b, scene.floor.a);
    glUniform2f(d.fade_program.uniform("u_center"), (d.bed_geometry.min_x + d.bed_geometry.max_x) * 0.5f,
                (d.bed_geometry.min_y + d.bed_geometry.max_y) * 0.5f);
    glUniform1f(d.fade_program.uniform("u_reach"),
                std::max(d.bed_geometry.max_x - d.bed_geometry.min_x, d.bed_geometry.max_y - d.bed_geometry.min_y) * 1.6f);
    d.floor.draw(GL_LINES);
    glDepthMask(GL_TRUE);
    glDisable(GL_BLEND);
    if (!below_bed)
        draw_plate(1.0f);

    if (show_toolpaths) {
        d.toolpath_renderer.set_reduced_detail(camera_moving);
        d.toolpath_renderer.render(view, projection);
        if (marker)
            d.draw_marker(*marker, view_proj, projection, eye);
        if (below_bed)
            draw_plate(kPlateSeenFromBelow);
        return;
    }
    d.part_program.use();
    glUniformMatrix4fv(d.part_program.uniform("u_view_proj"), 1, GL_FALSE, view_proj.data());
    glUniform3f(d.part_program.uniform("u_eye"), eye.x(), eye.y(), eye.z());
    const GLint model_matrix = d.part_program.uniform("u_model");
    const GLint part_color = d.part_program.uniform("u_color");
    const GLint cut_plane = d.part_program.uniform("u_plane");
    const GLint color_above = d.part_program.uniform("u_color_above");
    const GLint clip_above = d.part_program.uniform("u_clip_above");
    glUniform4f(cut_plane, 0.0f, 0.0f, 0.0f, 0.0f);
    glUniform1f(clip_above, 0.0f);
    glUniform1f(d.part_program.uniform("u_reveal"), reveal);
    glUniform1f(d.part_program.uniform("u_fade"), fade);
    // Opaque model parts first, then the see-through volumes over them.
    for (int pass = 0; pass < 2; ++pass) {
        const bool see_through = pass == 1;
        if (!see_through && fade < 1.0f) {
            // The showcase fading: the parts blended over the plate.
            glEnable(GL_BLEND);
            glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        }
        if (see_through) {
            glEnable(GL_BLEND);
            glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
            glDepthMask(GL_FALSE);
        }
        for (const PartState& state : parts) {
            auto batch = d.part_batches.find(state.part.mesh.get());
            if (batch == d.part_batches.end())
                continue;
            const bool selected = (selection && *selection == state.part.ref) ||
                                  std::find(group.begin(), group.end(), state.part.ref) != group.end();
            for (const PieceState& piece_state : state.pieces) {
                const MeshPiece& piece = piece_state.piece;
                if ((piece.kind != VolumeKind::ModelPart) != see_through)
                    continue;
                const Eigen::Matrix4f placed = state.transform * piece_state.transform;
                glUniformMatrix4fv(model_matrix, 1, GL_FALSE, placed.data());
                Color c = piece.kind == VolumeKind::ModelPart ? (selected ? kSelected : kModel) : volume_color(piece.kind);
                // A part in its filament's colour, the selection tinted; a part on the
                // default filament (0) prints with the first.
                const int filament = piece.filament >= 1 ? piece.filament : 1;
                if (piece.kind == VolumeKind::ModelPart && std::size_t(filament) <= filament_colours.size()) {
                    const auto& f = filament_colours[std::size_t(filament) - 1];
                    const float t = selected ? 0.45f : 0.0f;
                    c = Color{f[0] + (kSelected.r - f[0]) * t, f[1] + (kSelected.g - f[1]) * t, f[2] + (kSelected.b - f[2]) * t, 1.0f};
                }
                if (selected && highlighted_volume && *highlighted_volume == piece.volume)
                    c = piece.kind == VolumeKind::ModelPart ? Color{0.30f, 0.60f, 1.00f, 1.0f} : kHighlightedVolume;
                const bool cut = cut_view && cut_view->object == state.part.ref.object && piece.kind == VolumeKind::ModelPart;
                if (cut) {
                    // Above the plane: the selection's color; below: blue. A side not kept is grey.
                    const Color below = cut_view->keep_below ? Color{0.30f, 0.60f, 1.00f, 1.0f} : kDiscarded;
                    const Color above = cut_view->keep_above ? kSelected : kDiscarded;
                    c = below;
                    glUniform4f(cut_plane, cut_view->plane[0], cut_view->plane[1], cut_view->plane[2], cut_view->plane[3]);
                    glUniform4f(color_above, above.r, above.g, above.b, above.a);
                    glUniform1f(clip_above, cut_view->hide_above ? 1.0f : 0.0f);
                }
                glUniform4f(part_color, c.r, c.g, c.b, c.a);
                const auto preview = piece.kind == VolumeKind::ModelPart
                                         ? volume_previews.find({state.part.ref.object, piece.volume})
                                         : volume_previews.end();
                const auto preview_batch = preview != volume_previews.end() && preview->second
                                               ? d.paint_batches.find(preview->second.get())
                                               : d.paint_batches.end();
                if (preview_batch != d.paint_batches.end())
                    preview_batch->second.draw(GL_TRIANGLES);
                else
                    batch->second.draw(GL_TRIANGLES, static_cast<GLint>(piece.first_triangle * 3),
                                       static_cast<GLsizei>(piece.triangle_count * 3));
                if (cut) {
                    glUniform4f(cut_plane, 0.0f, 0.0f, 0.0f, 0.0f);
                    glUniform1f(clip_above, 0.0f);
                }
            }
        }
        if (see_through) {
            glDepthMask(GL_TRUE);
            glDisable(GL_BLEND);
        } else if (!paint_overlays.empty()) {
            // Paint lies on the parts: pulled toward the camera so it wins the depth test.
            glEnable(GL_POLYGON_OFFSET_FILL);
            glPolygonOffset(-1.0f, -2.0f);
            for (const PartState& state : parts)
                for (const PieceState& piece : state.pieces) {
                    auto overlay = paint_overlays.find({state.part.ref.object, piece.piece.volume});
                    if (overlay == paint_overlays.end() || !overlay->second)
                        continue;
                    auto batch = d.paint_batches.find(overlay->second.get());
                    if (batch == d.paint_batches.end())
                        continue;
                    const Eigen::Matrix4f placed = state.transform * piece.transform;
                    glUniformMatrix4fv(model_matrix, 1, GL_FALSE, placed.data());
                    for (const PaintOverlayMesh::Run& run : overlay->second->runs) {
                        std::array<float, 4> c{0.2f, 0.8f, 0.3f, 1.0f};
                        if (!paint_palette.empty())
                            c = paint_palette[std::min<std::size_t>(static_cast<std::size_t>(std::max(run.state, 0)), paint_palette.size() - 1)];
                        glUniform4f(part_color, c[0], c[1], c[2], 1.0f);
                        batch->second.draw(GL_TRIANGLES, static_cast<GLint>(run.first_triangle * 3),
                                           static_cast<GLsizei>(run.triangle_count * 3));
                    }
                }
            glDisable(GL_POLYGON_OFFSET_FILL);
        }
    }
    if (below_bed)
        draw_plate(kPlateSeenFromBelow);
    if (scene_overlay)
        d.draw_overlay(*scene_overlay, d.scene_slot, view_proj, eye);
    if (overlay)
        d.draw_overlay(*overlay, d.tool_slot, view_proj, eye);
}

void Viewport::set_dark(bool dark)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->dark = dark;
}

void Viewport::set_showcase(bool on)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->showcase = on;
    m_impl->showcase_start = m_impl->showcase_last = std::chrono::steady_clock::now();
}

void Viewport::set_focus(float left, float top, float right, float bottom)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    const float focus[4] = {left, top, right, bottom};
    if (std::equal(std::begin(focus), std::end(focus), std::begin(m_impl->focus)))
        return;
    std::copy(std::begin(focus), std::end(focus), std::begin(m_impl->focus));
    m_impl->camera.set_focus(left, top, right, bottom);
    m_impl->framed = false;
}

void Viewport::set_paint_overlay(int object, int volume, std::shared_ptr<const PaintOverlayMesh> overlay)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    if (overlay)
        m_impl->paint_overlays[{object, volume}] = std::move(overlay);
    else
        m_impl->paint_overlays.erase({object, volume});
}

void Viewport::set_volume_previews(int object, std::map<int, std::shared_ptr<const PaintOverlayMesh>> previews)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->volume_previews.clear();
    for (auto& [volume, mesh] : previews)
        if (mesh && !mesh->positions.empty())
            m_impl->volume_previews[{object, volume}] = std::move(mesh);
}

void Viewport::clear_volume_previews()
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->volume_previews.clear();
}

void Viewport::clear_paint_overlays()
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->paint_overlays.clear();
}

void Viewport::set_paint_palette(std::vector<std::array<float, 4>> palette)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->paint_palette = std::move(palette);
}

std::optional<Viewport::SurfaceHit> Viewport::pick_surface(float x_px, float y_px) const
{
    std::vector<PartState> parts;
    Eigen::Vector3f origin, direction, eye;
    {
        std::lock_guard<std::mutex> lock(m_impl->mutex);
        if (m_impl->has_toolpaths)
            return std::nullopt;
        m_impl->camera.ray(x_px, y_px, origin, direction);
        eye = m_impl->camera.eye();
        parts = m_impl->parts;
    }
    std::optional<SurfaceHit> best;
    float nearest = std::numeric_limits<float>::infinity();
    for (const PartState& state : parts)
        for (const PieceState& piece : state.pieces) {
            if (piece.piece.kind != VolumeKind::ModelPart)
                continue;
            const Eigen::Matrix4f placed = state.transform * piece.transform;
            std::size_t triangle = 0;
            const std::optional<float> t = intersect(*state.part.mesh, piece.piece.first_triangle, piece.piece.triangle_count,
                                                     piece.box, placed, origin, direction, &triangle);
            if (!t || *t >= nearest)
                continue;
            nearest = *t;
            const Eigen::Matrix4f inverse = placed.inverse();
            const Eigen::Vector3f hit = (inverse * (origin + direction * *t).homogeneous()).head<3>();
            const Eigen::Vector3f camera = (inverse * eye.homogeneous()).head<3>();
            best = SurfaceHit{state.part.ref, piece.piece.volume, triangle - piece.piece.first_triangle,
                              {hit.x(), hit.y(), hit.z()}, {camera.x(), camera.y(), camera.z()}};
        }
    return best;
}

std::optional<Viewport::SurfaceHit> Viewport::pick_surface_of(float x_px, float y_px, int object, int skip) const
{
    std::vector<PartState> parts;
    Eigen::Vector3f origin, direction, eye;
    {
        std::lock_guard<std::mutex> lock(m_impl->mutex);
        if (m_impl->has_toolpaths)
            return std::nullopt;
        m_impl->camera.ray(x_px, y_px, origin, direction);
        eye = m_impl->camera.eye();
        parts = m_impl->parts;
    }
    std::optional<SurfaceHit> best;
    float nearest = std::numeric_limits<float>::infinity();
    for (const PartState& state : parts) {
        if (state.part.ref.object != object)
            continue;
        for (const PieceState& piece : state.pieces) {
            if (piece.piece.kind != VolumeKind::ModelPart || piece.piece.volume == skip)
                continue;
            const Eigen::Matrix4f placed = state.transform * piece.transform;
            std::size_t triangle = 0;
            const std::optional<float> t = intersect(*state.part.mesh, piece.piece.first_triangle, piece.piece.triangle_count,
                                                     piece.box, placed, origin, direction, &triangle);
            if (!t || *t >= nearest)
                continue;
            nearest = *t;
            const Eigen::Matrix4f inverse = placed.inverse();
            const Eigen::Vector3f hit = (inverse * (origin + direction * *t).homogeneous()).head<3>();
            const Eigen::Vector3f camera = (inverse * eye.homogeneous()).head<3>();
            best = SurfaceHit{state.part.ref, piece.piece.volume, triangle - piece.piece.first_triangle,
                              {hit.x(), hit.y(), hit.z()}, {camera.x(), camera.y(), camera.z()}};
        }
    }
    return best;
}

bool Viewport::hits_volume(float x_px, float y_px, const PartRef& part, int volume, float margin_mm) const
{
    std::vector<PartState> parts;
    Eigen::Vector3f origin, direction;
    {
        std::lock_guard<std::mutex> lock(m_impl->mutex);
        if (m_impl->has_toolpaths)
            return false;
        m_impl->camera.ray(x_px, y_px, origin, direction);
        parts = m_impl->parts;
    }
    for (const PartState& state : parts) {
        if (!(state.part.ref == part))
            continue;
        for (const PieceState& piece : state.pieces) {
            if (piece.piece.volume != volume || piece.box.isEmpty())
                continue;
            // The ray in the volume's own coordinates, against its box (slab test).
            const Eigen::Matrix4f inverse = (state.transform * piece.transform).inverse();
            const Eigen::Vector3f o = (inverse * origin.homogeneous()).head<3>();
            const Eigen::Vector3f d = inverse.topLeftCorner<3, 3>() * direction;
            // The margin in world mm, as the volume may be scaled.
            const float scale = std::max(1e-6f, (state.transform * piece.transform).topLeftCorner<3, 3>().col(0).norm());
            const Eigen::Vector3f grow = Eigen::Vector3f::Constant(margin_mm / scale);
            const Eigen::Vector3f lo = piece.box.min() - grow, hi = piece.box.max() + grow;
            float t0 = -std::numeric_limits<float>::infinity(), t1 = std::numeric_limits<float>::infinity();
            bool hit = true;
            for (int a = 0; a < 3 && hit; ++a) {
                if (std::abs(d[a]) < 1e-9f) {
                    hit = o[a] >= lo[a] && o[a] <= hi[a];
                    continue;
                }
                float ta = (lo[a] - o[a]) / d[a], tb = (hi[a] - o[a]) / d[a];
                if (ta > tb)
                    std::swap(ta, tb);
                t0 = std::max(t0, ta);
                t1 = std::min(t1, tb);
                hit = t0 <= t1 && t1 >= 0;
            }
            if (hit)
                return true;
        }
    }
    return false;
}

void Viewport::set_bed(Bed bed)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->pending_bed = std::move(bed);
    m_impl->framed = false;
}

void Viewport::set_filament_colours(std::vector<std::array<float, 4>> colours)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->filament_colours = std::move(colours);
}

void Viewport::set_parts(std::vector<Part> parts)
{
    std::map<const PartMesh*, std::vector<PieceState>> pieces;
    std::vector<PartState> states;
    states.reserve(parts.size());
    for (Part& part : parts) {
        if (!part.mesh)
            continue;
        auto found = pieces.find(part.mesh.get());
        if (found == pieces.end())
            found = pieces.emplace(part.mesh.get(), pieces_of(*part.mesh)).first;
        const Eigen::Matrix4f transform = to_matrix(part.transform);
        states.push_back({std::move(part), transform, found->second});
    }
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    Impl& d = *m_impl;
    // Framed when the plate shows something for the first time or another plate;
    // an edit (a moved object, a new text, a cut) keeps the camera where it is.
    const bool frame = d.parts.empty() || d.frame_next_parts || !d.framed;
    d.parts = std::move(states);
    d.frame_next_parts = false;
    if (d.selection && std::none_of(d.parts.begin(), d.parts.end(),
                                    [&](const PartState& s) { return s.part.ref == *d.selection; }))
        d.selection.reset();
    if (frame)
        d.frame_scene_locked();
    // The showcase prints each model it's given from the plate up.
    if (d.showcase)
        d.showcase_start = d.showcase_last = std::chrono::steady_clock::now();
}

void Viewport::frame_next_parts()
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->frame_next_parts = true;
}

void Viewport::clear_parts()
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->parts.clear();
    m_impl->selection.reset();
    m_impl->group.clear();
}

void Viewport::set_part_transform(const PartRef& ref, const std::array<float, 16>& transform)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    for (PartState& state : m_impl->parts)
        if (state.part.ref == ref) {
            state.part.transform = transform;
            state.transform = to_matrix(transform);
        }
}

void Viewport::set_selection(std::optional<PartRef> selection)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->selection = selection;
}

void Viewport::set_volume_transform(int object, int volume, const std::array<float, 16>& transform)
{
    const Eigen::Matrix4f matrix = to_matrix(transform);
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    for (PartState& state : m_impl->parts) {
        if (state.part.ref.object != object)
            continue;
        for (PieceState& piece : state.pieces)
            if (piece.piece.volume == volume)
                piece.transform = matrix;
    }
}

std::optional<int> Viewport::highlighted_volume() const
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    return m_impl->highlighted_volume;
}

void Viewport::set_highlighted_volume(std::optional<int> volume)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->highlighted_volume = volume;
}

std::optional<PartRef> Viewport::selection() const
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    return m_impl->selection;
}

void Viewport::set_group(std::vector<PartRef> group)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->group = std::move(group);
}

std::vector<PartRef> Viewport::group() const
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    return m_impl->group;
}

std::optional<PartRef> Viewport::pick(float x_px, float y_px) const
{
    const auto hit = pick_face(x_px, y_px);
    if (!hit)
        return std::nullopt;
    return hit->part;
}

std::optional<Viewport::VolumeHit> Viewport::pick_volume(float x_px, float y_px) const
{
    std::vector<PartState> parts;
    Eigen::Vector3f origin, direction;
    {
        std::lock_guard<std::mutex> lock(m_impl->mutex);
        if (m_impl->has_toolpaths)
            return std::nullopt;   // the preview shows no parts
        m_impl->camera.ray(x_px, y_px, origin, direction);
        parts = m_impl->parts;
    }
    std::optional<VolumeHit> part_hit, other_hit;
    float part_t = std::numeric_limits<float>::infinity();
    float other_t = std::numeric_limits<float>::infinity();
    for (const PartState& state : parts)
        for (const PieceState& piece : state.pieces) {
            const std::optional<float> t = intersect(*state.part.mesh, piece.piece.first_triangle, piece.piece.triangle_count,
                                                     piece.box, state.transform * piece.transform, origin, direction);
            if (!t)
                continue;
            const bool is_part = piece.piece.kind == VolumeKind::ModelPart;
            float& nearest = is_part ? part_t : other_t;
            if (*t < nearest) {
                nearest = *t;
                (is_part ? part_hit : other_hit) = VolumeHit{state.part.ref, piece.piece.volume, piece.piece.kind};
            }
        }
    return other_hit ? other_hit : part_hit;
}

std::optional<float> Viewport::vertical_drag(const std::array<float, 3>& anchor, float x0, float y0, float x1, float y1) const
{
    Eigen::Vector3f o0, d0, o1, d1;
    Eigen::Vector3f forward;
    {
        std::lock_guard<std::mutex> lock(m_impl->mutex);
        m_impl->camera.ray(x0, y0, o0, d0);
        m_impl->camera.ray(x1, y1, o1, d1);
    }
    // The upright plane through the anchor, facing the camera horizontally.
    Eigen::Vector3f normal(d0.x(), d0.y(), 0.0f);
    if (normal.norm() < 1e-4f)
        return std::nullopt;   // looking straight down: no upright plane faces the camera
    normal.normalize();
    const Eigen::Vector3f a(anchor[0], anchor[1], anchor[2]);
    const auto hit = [&](const Eigen::Vector3f& o, const Eigen::Vector3f& d) -> std::optional<Eigen::Vector3f> {
        const float denominator = d.dot(normal);
        if (std::abs(denominator) < 1e-6f)
            return std::nullopt;
        return o + d * ((a - o).dot(normal) / denominator);
    };
    const auto p0 = hit(o0, d0);
    const auto p1 = hit(o1, d1);
    if (!p0 || !p1)
        return std::nullopt;
    return p1->z() - p0->z();
}

std::optional<Viewport::FaceHit> Viewport::pick_face(float x_px, float y_px) const
{
    std::vector<PartState> parts;
    Eigen::Vector3f origin, direction;
    {
        std::lock_guard<std::mutex> lock(m_impl->mutex);
        if (m_impl->has_toolpaths)
            return std::nullopt;
        m_impl->camera.ray(x_px, y_px, origin, direction);
        parts = m_impl->parts;
    }
    // Only parts: the other volumes are drawn see-through and not printed.
    std::optional<FaceHit> best;
    float nearest = std::numeric_limits<float>::infinity();
    for (const PartState& state : parts)
        for (const PieceState& piece : state.pieces) {
            if (piece.piece.kind != VolumeKind::ModelPart)
                continue;
            const Eigen::Matrix4f placed = state.transform * piece.transform;
            std::size_t triangle = 0;
            const std::optional<float> t = intersect(*state.part.mesh, piece.piece.first_triangle, piece.piece.triangle_count,
                                                     piece.box, placed, origin, direction, &triangle);
            if (t && *t < nearest) {
                nearest = *t;
                Eigen::Vector3f n = world_normal(*state.part.mesh, triangle, placed);
                // The face seen is the one facing the camera, whatever the mesh's winding says.
                if (n.dot(direction) > 0.0f)
                    n = -n;
                best = FaceHit{state.part.ref, {n.x(), n.y(), n.z()}};
            }
        }
    return best;
}

std::optional<std::array<float, 2>> Viewport::bed_point(float x_px, float y_px) const
{
    Eigen::Vector3f origin, direction;
    {
        std::lock_guard<std::mutex> lock(m_impl->mutex);
        m_impl->camera.ray(x_px, y_px, origin, direction);
    }
    if (std::abs(direction.z()) < 1e-6f)
        return std::nullopt;
    const float t = -origin.z() / direction.z();
    if (t <= 0)
        return std::nullopt;
    const Eigen::Vector3f hit = origin + direction * t;
    return std::array<float, 2>{hit.x(), hit.y()};
}

void Viewport::set_overlay(std::shared_ptr<const Overlay> overlay)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->overlay = std::move(overlay);
}

void Viewport::set_scene_overlay(std::shared_ptr<const Overlay> overlay)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->scene_overlay = std::move(overlay);
}

void Viewport::set_cut_view(std::optional<CutView> view)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->cut_view = view;
}

void Viewport::ray(float x_px, float y_px, std::array<float, 3>& origin, std::array<float, 3>& direction) const
{
    Eigen::Vector3f o, d;
    {
        std::lock_guard<std::mutex> lock(m_impl->mutex);
        m_impl->camera.ray(x_px, y_px, o, d);
    }
    origin = {o.x(), o.y(), o.z()};
    direction = {d.x(), d.y(), d.z()};
}

std::optional<std::array<float, 3>> Viewport::plane_point(float x_px, float y_px, const std::array<float, 3>& origin,
                                                          const std::array<float, 3>& normal) const
{
    Eigen::Vector3f o, d;
    {
        std::lock_guard<std::mutex> lock(m_impl->mutex);
        m_impl->camera.ray(x_px, y_px, o, d);
    }
    const Eigen::Vector3f n(normal[0], normal[1], normal[2]);
    const Eigen::Vector3f p(origin[0], origin[1], origin[2]);
    const float denominator = d.dot(n);
    if (std::abs(denominator) < 1e-6f)
        return std::nullopt;
    const float t = (p - o).dot(n) / denominator;
    if (t <= 0)
        return std::nullopt;
    const Eigen::Vector3f hit = o + d * t;
    return std::array<float, 3>{hit.x(), hit.y(), hit.z()};
}

void Viewport::set_toolpaths(std::shared_ptr<const libvgcode::GCodeInputData> toolpaths)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->toolpaths = std::move(toolpaths);
    m_impl->toolpaths_dirty = true;
    m_impl->toolpaths_restoring = false;
    m_impl->layer_range = {0, static_cast<std::size_t>(-1)};
}

void Viewport::clear_toolpaths()
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    if (!m_impl->toolpaths)
        return;
    m_impl->toolpaths.reset();
    m_impl->toolpaths_dirty = true;
    m_impl->toolpaths_restoring = false;
}

void Viewport::set_layer_range(std::size_t first, std::size_t last)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    if (m_impl->layer_range[0] != first || m_impl->layer_range[1] != last)
        m_impl->toolpath_pick.reset();
    m_impl->layer_range = {first, last};
    m_impl->toolpath_view_dirty = true;
}

void Viewport::set_toolpath_coloring(ToolpathColoring coloring)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->coloring = coloring;
    m_impl->toolpath_view_dirty = true;
}

void Viewport::set_move_position(float fraction)
{
    fraction = std::clamp(fraction, 0.0f, 1.0f);
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    if (fraction == m_impl->move_position)
        return;
    m_impl->move_position = fraction;
    m_impl->toolpath_pick.reset();
    m_impl->toolpath_view_dirty = true;
}

std::optional<ToolpathPoint> Viewport::take_current_move(bool& changed)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    changed = m_impl->current_move_changed;
    m_impl->current_move_changed = false;
    return m_impl->current_move;
}

std::optional<ToolpathPoint> Viewport::pick_toolpath(float x_px, float y_px)
{
    Impl& d = *m_impl;
    Eigen::Matrix4f view, projection;
    int width = 0, height = 0;
    {
        std::lock_guard<std::mutex> lock(d.mutex);
        if (!d.has_toolpaths)
            return std::nullopt;
        view = d.camera.view();
        projection = d.camera.projection();
        width = d.surface_width;
        height = d.surface_height;
    }
    // The renderer is the GL thread's own; the scene lock isn't needed to read it there.
    std::optional<ToolpathPoint> hit = d.toolpath_renderer.pick(x_px, y_px, view, projection, width, height);
    std::lock_guard<std::mutex> lock(d.mutex);
    if (hit)
        d.toolpath_pick = Eigen::Vector3f(hit->position[0], hit->position[1], hit->position[2]);
    else
        d.toolpath_pick.reset();
    return hit;
}

void Viewport::clear_toolpath_pick()
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->toolpath_pick.reset();
}

void Viewport::orbit(float dx_px, float dy_px)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->camera.orbit(dx_px, dy_px);
}

void Viewport::pan(float dx_px, float dy_px)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->camera.pan(dx_px, dy_px);
}

void Viewport::zoom(float factor, float focus_x_px, float focus_y_px)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->camera.zoom(factor, focus_x_px, focus_y_px);
}

void Viewport::fit()
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->frame_scene_locked();
}

void Viewport::set_camera_moving(bool moving)
{
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->camera_moving = moving;
}

} // namespace orca::viewport
