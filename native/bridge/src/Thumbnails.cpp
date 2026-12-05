#include "Thumbnails.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <limits>
#include <string>
#include <vector>

#include "libslic3r/Geometry.hpp"
#include "libslic3r/Model.hpp"
#include "libslic3r/Point.hpp"
#include "libslic3r/PrintConfig.hpp"
#include "libslic3r/TriangleMesh.hpp"

namespace orca::engine {

using namespace Slic3r;

namespace {

// gouraud_light.vs, in eye space.
const Vec3f LIGHT_TOP_DIR(-0.4574957f, 0.4574957f, 0.7624929f);
const Vec3f LIGHT_FRONT_DIR(0.6985074f, 0.1397015f, 0.6985074f);
constexpr float INTENSITY_CORRECTION = 0.6f;
constexpr float LIGHT_TOP_DIFFUSE = 0.8f * INTENSITY_CORRECTION;
constexpr float LIGHT_TOP_SPECULAR = 0.125f * INTENSITY_CORRECTION;
constexpr float LIGHT_TOP_SHININESS = 20.0f;
constexpr float LIGHT_FRONT_DIFFUSE = 0.3f * INTENSITY_CORRECTION;
constexpr float INTENSITY_AMBIENT = 0.3f;
// The thumbnail's emission_factor.
constexpr float EMISSION = 0.1f;
constexpr int SUPERSAMPLE = 2;

// A model part as seen: its vertices in eye space, its own faces, its colour.
struct Part {
    std::vector<Vec3f> eye;
    const std::vector<stl_triangle_vertex_indices>* faces;
    Vec3f color;
};

// "#RRGGBB" (or "#RRGGBBAA"), else Orca's default filament orange.
Vec3f parse_color(const std::string& text)
{
    if (text.size() >= 7 && text[0] == '#') {
        try {
            const unsigned long rgb = std::stoul(text.substr(1, 6), nullptr, 16);
            return Vec3f(float((rgb >> 16) & 0xFF), float((rgb >> 8) & 0xFF), float(rgb & 0xFF)) / 255.f;
        } catch (...) {
        }
    }
    return Vec3f(0.95f, 0.46f, 0.12f);
}

// Camera::set_default_orientation ("iso"): zenith 45°, azimuth 45°.
Eigen::Matrix3f iso_rotation()
{
    const float theta = float(Geometry::deg2rad(-45.0));
    const float phi = float(Geometry::deg2rad(45.0));
    return (Eigen::AngleAxisf(theta, Vec3f::UnitX()) * Eigen::AngleAxisf(phi, Vec3f::UnitZ())).toRotationMatrix();
}

std::vector<Part> plate_parts(const Model& model, const DynamicPrintConfig& config, bool printable_only)
{
    std::vector<Vec3f> colors;
    if (const auto* option = config.option<ConfigOptionStrings>("filament_colour"))
        for (const std::string& text : option->values)
            colors.push_back(parse_color(text));
    if (colors.empty())
        colors.push_back(parse_color(""));

    const Eigen::Matrix3f view = iso_rotation();
    std::vector<Part> out;
    for (const ModelObject* object : model.objects) {
        for (const ModelInstance* instance : object->instances) {
            if (printable_only && !instance->printable)
                continue;
            for (const ModelVolume* volume : object->volumes) {
                if (!volume->is_model_part())
                    continue;
                int extruder = volume->extruder_id();
                if (extruder < 1)
                    extruder = 1;
                const Vec3f color = colors[std::min<std::size_t>(std::size_t(extruder - 1), colors.size() - 1)];
                const Transform3d matrix = instance->get_matrix() * volume->get_matrix();
                const indexed_triangle_set& its = volume->mesh().its;
                Part part{std::vector<Vec3f>(its.vertices.size()), &its.indices, color};
                for (std::size_t i = 0; i < its.vertices.size(); ++i)
                    part.eye[i] = view * (matrix * its.vertices[i].cast<double>()).cast<float>();
                out.push_back(std::move(part));
            }
        }
    }
    return out;
}

// One picture of [triangles] at width × height, rows bottom to top.
ThumbnailData draw(const std::vector<Part>& parts, int width, int height)
{
    ThumbnailData data;
    data.set(unsigned(width), unsigned(height));
    std::fill(data.pixels.begin(), data.pixels.end(), 0);
    if (parts.empty() || width <= 0 || height <= 0)
        return data;

    // zoom_to_box: the parts' extent in the view, with a small margin, fitted to the picture.
    Vec3f lo = Vec3f::Constant(std::numeric_limits<float>::max());
    Vec3f hi = Vec3f::Constant(std::numeric_limits<float>::lowest());
    for (const Part& part : parts)
        for (const Vec3f& p : part.eye) {
            lo = lo.cwiseMin(p);
            hi = hi.cwiseMax(p);
        }
    const Vec3f size = (hi - lo).cwiseMax(Vec3f::Constant(1e-3f));
    const float margin = 1.04f;
    const int w = width * SUPERSAMPLE;
    const int h = height * SUPERSAMPLE;
    const float scale = std::min(float(w) / (size.x() * margin), float(h) / (size.y() * margin));
    const Vec2f centre((lo.x() + hi.x()) / 2.f, (lo.y() + hi.y()) / 2.f);

    std::vector<float> depth(std::size_t(w) * std::size_t(h), std::numeric_limits<float>::lowest());
    std::vector<Vec3f> color(std::size_t(w) * std::size_t(h), Vec3f::Zero());
    const Vec3f to_eye(0.f, 0.f, 1.f); // orthographic: the viewer is along +Z

    for (const Part& part : parts)
    for (const stl_triangle_vertex_indices& face : *part.faces) {
        const std::array<Vec3f, 3> e{part.eye[face[0]], part.eye[face[1]], part.eye[face[2]]};
        Vec3f normal = (e[1] - e[0]).cross(e[2] - e[0]);
        const float length = normal.norm();
        if (length <= 0.f)
            continue;
        normal /= length;
        // Back faces are hidden by the front ones; lit as seen, for open meshes.
        if (normal.z() < 0.f)
            normal = -normal;
        const float diffuse = INTENSITY_AMBIENT + std::max(normal.dot(LIGHT_TOP_DIR), 0.f) * LIGHT_TOP_DIFFUSE +
                        std::max(normal.dot(LIGHT_FRONT_DIR), 0.f) * LIGHT_FRONT_DIFFUSE;
        const Vec3f reflected = 2.f * normal.dot(LIGHT_TOP_DIR) * normal - LIGHT_TOP_DIR;
        const float specular = LIGHT_TOP_SPECULAR * std::pow(std::max(to_eye.dot(reflected), 0.f), LIGHT_TOP_SHININESS);
        const Vec3f shade = (part.color * (diffuse + EMISSION) + Vec3f::Constant(specular)).cwiseMin(Vec3f::Ones());

        std::array<Vec2f, 3> s;
        for (int i = 0; i < 3; ++i)
            s[i] = Vec2f((e[i].x() - centre.x()) * scale + w / 2.f, (e[i].y() - centre.y()) * scale + h / 2.f);
        const float area = (s[1] - s[0]).x() * (s[2] - s[0]).y() - (s[1] - s[0]).y() * (s[2] - s[0]).x();
        if (std::abs(area) < 1e-12f)
            continue;
        const int x0 = std::max(0, int(std::floor(std::min({s[0].x(), s[1].x(), s[2].x()}))));
        const int x1 = std::min(w - 1, int(std::ceil(std::max({s[0].x(), s[1].x(), s[2].x()}))));
        const int y0 = std::max(0, int(std::floor(std::min({s[0].y(), s[1].y(), s[2].y()}))));
        const int y1 = std::min(h - 1, int(std::ceil(std::max({s[0].y(), s[1].y(), s[2].y()}))));
        for (int y = y0; y <= y1; ++y)
            for (int x = x0; x <= x1; ++x) {
                const Vec2f p(x + 0.5f, y + 0.5f);
                const float b0 = ((s[1] - p).x() * (s[2] - p).y() - (s[1] - p).y() * (s[2] - p).x()) / area;
                const float b1 = ((s[2] - p).x() * (s[0] - p).y() - (s[2] - p).y() * (s[0] - p).x()) / area;
                const float b2 = 1.f - b0 - b1;
                if (b0 < 0.f || b1 < 0.f || b2 < 0.f)
                    continue;
                const float z = b0 * e[0].z() + b1 * e[1].z() + b2 * e[2].z();
                const std::size_t at = std::size_t(y) * std::size_t(w) + std::size_t(x);
                if (z <= depth[at])
                    continue;
                depth[at] = z;
                color[at] = shade;
            }
    }

    // Average each SUPERSAMPLE² block: colour over the covered samples, coverage as alpha.
    for (int y = 0; y < height; ++y)
        for (int x = 0; x < width; ++x) {
            Vec3f sum = Vec3f::Zero();
            int covered = 0;
            for (int sy = 0; sy < SUPERSAMPLE; ++sy)
                for (int sx = 0; sx < SUPERSAMPLE; ++sx) {
                    const std::size_t at = std::size_t(y * SUPERSAMPLE + sy) * std::size_t(w) + std::size_t(x * SUPERSAMPLE + sx);
                    if (depth[at] == std::numeric_limits<float>::lowest())
                        continue;
                    sum += color[at];
                    ++covered;
                }
            if (covered == 0)
                continue;
            const Vec3f c = sum / float(covered);
            unsigned char* px = &data.pixels[(std::size_t(y) * std::size_t(width) + std::size_t(x)) * 4];
            px[0] = (unsigned char) std::lround(c.x() * 255.f);
            px[1] = (unsigned char) std::lround(c.y() * 255.f);
            px[2] = (unsigned char) std::lround(c.z() * 255.f);
            px[3] = (unsigned char) std::lround(255.f * float(covered) / float(SUPERSAMPLE * SUPERSAMPLE));
        }
    return data;
}

} // namespace

ThumbnailsList render_thumbnails(const Model& model, const DynamicPrintConfig& config, const ThumbnailsParams& params)
{
    ThumbnailsList out;
    const std::vector<Part> parts = plate_parts(model, config, params.printable_only);
    for (const Vec2d& size : params.sizes) {
        const int width = int(std::lround(size.x()));
        const int height = int(std::lround(size.y()));
        if (width <= 0 || height <= 0)
            continue;
        ThumbnailData data = draw(parts, width, height);
        if (data.is_valid())
            out.push_back(std::move(data));
    }
    return out;
}

} // namespace orca::engine
