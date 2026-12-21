#include "ToolpathRenderer.hpp"

#include <GLES3/gl3.h>
#include <android/log.h>

#include <algorithm>
#include <cmath>
#include <exception>
#include <limits>

#include "libvgcode/include/GCodeInputData.hpp"
#include "libvgcode/include/PathVertex.hpp"
#include "libvgcode/include/Types.hpp"
#include "libvgcode/include/Viewer.hpp"
#include "orca_viewport/Viewport.hpp"

namespace orca::viewport {

namespace {

constexpr const char* kLogTag = "OrcaViewport";

libvgcode::Mat4x4 to_vgcode(const Eigen::Matrix4f& m)
{
    // Both column-major.
    libvgcode::Mat4x4 out{};
    std::copy(m.data(), m.data() + 16, out.begin());
    return out;
}

libvgcode::EViewType to_view_type(ToolpathColoring coloring)
{
    using V = libvgcode::EViewType;
    switch (coloring) {
    case ToolpathColoring::FeatureType: return V::FeatureType;
    case ToolpathColoring::Height: return V::Height;
    case ToolpathColoring::Width: return V::Width;
    case ToolpathColoring::Speed: return V::Speed;
    case ToolpathColoring::FanSpeed: return V::FanSpeed;
    case ToolpathColoring::Temperature: return V::Temperature;
    case ToolpathColoring::VolumetricFlowRate: return V::VolumetricFlowRate;
    case ToolpathColoring::LayerTime: return V::LayerTimeLinear;
    case ToolpathColoring::Filament: return V::Tool;
    }
    return V::FeatureType;
}

} // namespace

ToolpathRenderer::ToolpathRenderer() = default;
ToolpathRenderer::~ToolpathRenderer() = default;

void ToolpathRenderer::on_context_created()
{
    // The old viewer's GL names are dead. Deleting them now, before anything else
    // exists in the fresh context, cannot touch live objects.
    m_viewer.reset();
    m_initialized = false;
    m_loaded = false;
}

bool ToolpathRenderer::ensure_initialized()
{
    if (m_initialized)
        return true;
    m_viewer = std::make_unique<libvgcode::Viewer>();
    try {
        m_viewer->init(reinterpret_cast<const char*>(glGetString(GL_VERSION)));
        // A second, lighter set of the toolpaths, drawn as lines while the camera moves:
        // everything but the infill under the skins, which can't be seen from outside the print,
        // and every layer whole at the ends of the shown range, where it's cut open.
        m_viewer->set_reduced_detail_mode(libvgcode::EReducedDetailMode::ShellOnly);
        // The desktop's look outside its realistic view: no glossy highlight. Gloss cuts every
        // extrusion at its joints in the fragment shader, which then runs for every layer hidden
        // behind the visible one, many per pixel on a big print.
        m_viewer->set_gloss(false);
        // The move position walks the top shown layer only, the layers below drawn whole
        // (grey while it's short of the layer's end), as the desktop's move slider does.
        if (!m_viewer->is_top_layer_only_view_range())
            m_viewer->toggle_top_layer_only_view_range();
        m_initialized = true;
    } catch (const std::exception& e) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Toolpath renderer setup failed: %s", e.what());
        m_viewer.reset();
    }
    return m_initialized;
}

bool ToolpathRenderer::load(const libvgcode::GCodeInputData& toolpaths)
{
    if (!ensure_initialized())
        return false;
    libvgcode::GCodeInputData copy = toolpaths;   // the viewer keeps its own
    m_viewer->reset_default_extrusion_roles_colors();
    m_viewer->load(std::move(copy));
    m_loaded = m_viewer->get_layers_count() > 0;
    m_move_fraction = 1.0f;
    return m_loaded;
}

void ToolpathRenderer::release()
{
    if (m_viewer)
        m_viewer->reset();
    m_loaded = false;
}

std::size_t ToolpathRenderer::layer_count() const
{
    return m_loaded ? m_viewer->get_layers_count() : 0;
}

void ToolpathRenderer::set_layer_range(std::size_t first, std::size_t last)
{
    const std::size_t count = layer_count();
    if (count == 0)
        return;
    last = std::min(last, count - 1);
    first = std::min(first, last);
    const libvgcode::Interval& shown = m_viewer->get_layers_view_range();
    if (shown[0] == first && shown[1] == last)
        return;
    // Resets the moves shown to the whole top layer.
    m_viewer->set_layers_view_range(first, last);
    m_move_fraction = 1.0f;
}

void ToolpathRenderer::set_move_fraction(float fraction)
{
    if (!m_loaded)
        return;
    fraction = std::clamp(fraction, 0.0f, 1.0f);
    if (fraction == m_move_fraction)
        return;
    m_move_fraction = fraction;
    const libvgcode::Interval enabled = m_viewer->get_view_enabled_range();
    const auto span = static_cast<float>(enabled[1] - enabled[0]);
    const auto last = enabled[0] + static_cast<libvgcode::Interval::value_type>(std::lround(span * fraction));
    const libvgcode::Interval& visible = m_viewer->get_view_visible_range();
    // Each change rebuilds the shown set, so only a real one.
    if (visible[0] != enabled[0] || visible[1] != last)
        m_viewer->set_view_visible_range(enabled[0], last);
}

std::optional<ToolpathPoint> ToolpathRenderer::current_move() const
{
    if (!m_loaded || m_move_fraction >= 1.0f)
        return std::nullopt;
    const std::size_t id = m_viewer->get_current_vertex_id();
    const libvgcode::PathVertex& v = m_viewer->get_vertex_at(id);
    return point_at(id, Eigen::Vector3f(v.position[0], v.position[1], v.position[2]));
}

ToolpathPoint ToolpathRenderer::point_at(std::size_t vertex, const Eigen::Vector3f& position) const
{
    const libvgcode::PathVertex& v = m_viewer->get_vertex_at(vertex);
    ToolpathPoint p;
    p.position = {position.x(), position.y(), position.z()};
    p.role = static_cast<int>(v.role);
    p.travel = !v.is_extrusion();
    p.speed = v.feedrate;
    p.actual_speed = v.actual_feedrate;
    p.flow = v.volumetric_rate();
    p.width = v.width;
    p.height = v.height;
    p.fan = v.fan_speed;
    p.temperature = v.temperature;
    p.layer = static_cast<int>(v.layer_id);
    p.layer_z = m_viewer->get_layer_z(v.layer_id);
    p.layer_time = v.layer_duration;
    p.elapsed = m_viewer->get_estimated_time_at(vertex);
    p.extruder = static_cast<int>(v.extruder_id);
    return p;
}

std::optional<ToolpathPoint> ToolpathRenderer::pick(float x_px, float y_px, const Eigen::Matrix4f& view,
                                                    const Eigen::Matrix4f& projection, int width_px, int height_px) const
{
    if (!m_loaded || width_px <= 0 || height_px <= 0)
        return std::nullopt;
    // Every shown move: the layers below the top one are drawn whole, up to the move position.
    const std::size_t first = std::max<std::size_t>(m_viewer->get_view_full_range()[0], 1);
    const std::size_t last = std::min<std::size_t>(m_viewer->get_view_visible_range()[1], m_viewer->get_vertices_count() - 1);
    const Eigen::Matrix4f view_proj = projection * view;
    // Screen pixels per mm at a clip w of 1 (the perspective divides by distance).
    const float px_per_mm = 0.5f * static_cast<float>(height_px) * projection(1, 1);
    constexpr float kReachPx = 28.0f;   // a fingertip

    struct Screen { Eigen::Vector2f px; float depth; float w; bool ok; };
    const auto project = [&](const libvgcode::Vec3& p) {
        const Eigen::Vector4f clip = view_proj * Eigen::Vector4f(p[0], p[1], p[2], 1.0f);
        Screen s{};
        s.ok = clip.w() > 1e-4f;
        if (!s.ok)
            return s;
        const float inv = 1.0f / clip.w();
        s.px = Eigen::Vector2f((clip.x() * inv * 0.5f + 0.5f) * static_cast<float>(width_px),
                               (0.5f - clip.y() * inv * 0.5f) * static_cast<float>(height_px));
        s.depth = clip.z() * inv;
        s.w = clip.w();
        return s;
    };

    const Eigen::Vector2f tap(x_px, y_px);
    std::size_t covering = 0, nearest = 0;
    float covering_depth = std::numeric_limits<float>::infinity();
    float nearest_distance = kReachPx;
    float covering_t = 0.0f, nearest_t = 0.0f;
    Screen a = project(m_viewer->get_vertex_at(first - 1).position);
    for (std::size_t i = first; i <= last; ++i) {
        const libvgcode::PathVertex& v = m_viewer->get_vertex_at(i);
        const Screen b = project(v.position);
        const Screen from = a;
        a = b;
        if (!v.is_extrusion() || !m_viewer->is_extrusion_role_visible(v.role) || !from.ok || !b.ok)
            continue;
        const Eigen::Vector2f ab = b.px - from.px;
        const float len2 = ab.squaredNorm();
        const float t = len2 > 1e-6f ? std::clamp((tap - from.px).dot(ab) / len2, 0.0f, 1.0f) : 0.0f;
        const float distance = (from.px + ab * t - tap).norm();
        if (distance > kReachPx)
            continue;
        // Half the extrusion's width on screen where the finger is.
        const float w = from.w + (b.w - from.w) * t;
        const float half_width = std::max(0.5f * v.width * px_per_mm / w, 2.0f) + 1.5f;
        const float depth = from.depth + (b.depth - from.depth) * t;
        if (distance <= half_width && depth < covering_depth) {
            covering_depth = depth;
            covering = i;
            covering_t = t;
        }
        if (distance < nearest_distance) {
            nearest_distance = distance;
            nearest = i;
            nearest_t = t;
        }
    }
    const std::size_t hit = covering != 0 ? covering : nearest;
    if (hit == 0)
        return std::nullopt;
    const float t = covering != 0 ? covering_t : nearest_t;
    const libvgcode::Vec3& p0 = m_viewer->get_vertex_at(hit - 1).position;
    const libvgcode::Vec3& p1 = m_viewer->get_vertex_at(hit).position;
    const Eigen::Vector3f at(p0[0] + (p1[0] - p0[0]) * t, p0[1] + (p1[1] - p0[1]) * t, p0[2] + (p1[2] - p0[2]) * t);
    return point_at(hit, at);
}

void ToolpathRenderer::set_coloring(ToolpathColoring coloring)
{
    if (m_viewer)
        m_viewer->set_view_type(to_view_type(coloring));
}

void ToolpathRenderer::set_reduced_detail(bool reduced)
{
    if (m_viewer && m_viewer->is_reduced_detail() != reduced)
        m_viewer->set_reduced_detail(reduced);
}

std::array<Eigen::Vector3f, 2> ToolpathRenderer::bounds() const
{
    if (!m_loaded)
        return {Eigen::Vector3f::Zero(), Eigen::Vector3f::Zero()};
    const libvgcode::AABox box = m_viewer->get_extrusion_bounding_box();
    return {Eigen::Vector3f(box[0][0], box[0][1], box[0][2]), Eigen::Vector3f(box[1][0], box[1][1], box[1][2])};
}

void ToolpathRenderer::render(const Eigen::Matrix4f& view, const Eigen::Matrix4f& projection)
{
    if (!m_loaded)
        return;
    m_viewer->render(to_vgcode(view), to_vgcode(projection));
    // libvgcode leaves its own program and buffers bound.
    glUseProgram(0);
    glBindVertexArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
}

} // namespace orca::viewport
