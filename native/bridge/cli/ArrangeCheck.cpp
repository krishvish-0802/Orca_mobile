#include "ArrangeCheck.hpp"

#include <cstdio>
#include <iostream>
#include <sstream>
#include <vector>

#include "libslic3r/BoundingBox.hpp"
#include "libslic3r/ClipperUtils.hpp"
#include "libslic3r/Geometry.hpp"
#include "libslic3r/Geometry/ConvexHull.hpp"
#include "libslic3r/Model.hpp"
#include "libslic3r/Polyline.hpp"
#include "orca_engine/PlateTools.hpp"
#include "orca_engine/Project.hpp"

namespace orca::cli {
namespace {

// A piece's outline from above, where it now stands: the hull of its parts' vertices, taken
// apart from the arranger's own outlines. A flat upright piece is a line from above; it is
// widened a little so that crossing it still counts.
Slic3r::Polygon placed_outline(const Slic3r::ModelObject& object, const Slic3r::ModelInstance& instance)
{
    Slic3r::Points points;
    for (const Slic3r::ModelVolume* volume : object.volumes) {
        if (!volume->is_model_part())
            continue;
        const Slic3r::Transform3d matrix = instance.get_matrix() * volume->get_matrix();
        for (const auto& vertex : volume->mesh().its.vertices) {
            const Slic3r::Vec3d p = matrix * vertex.cast<double>();
            points.emplace_back(Slic3r::scaled(p.x()), Slic3r::scaled(p.y()));
        }
    }
    Slic3r::Polygon hull = Slic3r::Geometry::convex_hull(std::move(points));
    if (hull.points.size() >= 3 && std::abs(hull.area()) > Slic3r::scaled<double>(0.01) * Slic3r::scaled<double>(0.01))
        return hull;
    const Slic3r::Polygons widened = Slic3r::offset(Slic3r::Polyline(hull.points), float(Slic3r::scaled(0.05)));
    return widened.empty() ? hull : widened.front();
}

} // namespace

int run_arrange_check(const std::string& model_path)
{
    auto project = engine::Project::load(model_path);
    const std::size_t pieces = project->split_to_objects(0).size();
    const engine::PlateChange change = engine::arrange(*project, engine::PlateConfig{}, engine::ArrangeOptions{}, nullptr);

    std::vector<Slic3r::Polygon> outlines;
    // Where each piece went, for reading a failure: its offset, its outline from its vertices
    // and the one OrcaSlicer gives the arranger (both in mm, as boxes), and that one's corners.
    std::ostringstream details;
    auto box = [](const Slic3r::Polygon& outline) {
        std::ostringstream out;
        if (outline.points.empty())
            return std::string("null");
        const Slic3r::BoundingBox b = outline.bounding_box();
        out << "[" << Slic3r::unscale<double>(b.min.x()) << "," << Slic3r::unscale<double>(b.min.y()) << ","
            << Slic3r::unscale<double>(b.max.x()) << "," << Slic3r::unscale<double>(b.max.y()) << "]";
        return out.str();
    };
    project->inspect([&](const Slic3r::Model& model) {
        for (const Slic3r::ModelObject* object : model.objects)
            for (const Slic3r::ModelInstance* instance : object->instances) {
                outlines.push_back(placed_outline(*object, *instance));
                Slic3r::Polygon reported = object->convex_hull_2d(instance->get_matrix());
                details << (details.tellp() > 0 ? "," : "") << "{\"name\":\"" << object->name << "\",\"offset\":["
                        << instance->get_offset().x() << "," << instance->get_offset().y() << "],\"vertices\":"
                        << box(outlines.back()) << ",\"orca\":" << box(reported) << ",\"orcaCorners\":"
                        << reported.points.size() << "}";
            }
    });

    std::ostringstream overlaps;
    int overlap_count = 0;
    const double tolerance = Slic3r::scaled<double>(0.01) * Slic3r::scaled<double>(0.01);
    for (std::size_t i = 0; i < outlines.size(); ++i)
        for (std::size_t j = i + 1; j < outlines.size(); ++j) {
            double area = 0;
            for (const Slic3r::Polygon& shared : Slic3r::intersection(outlines[i], outlines[j]))
                area += std::abs(shared.area());
            if (area > tolerance) {
                overlaps << (overlap_count++ ? "," : "") << "[" << i << "," << j << "]";
            }
        }

    std::cout << "{\"pieces\":" << pieces << ",\"placed\":" << change.placed << ",\"notPlaced\":" << change.not_placed
              << ",\"overlaps\":[" << overlaps.str() << "],\"pieces_at\":[" << details.str() << "]}\n";
    return overlap_count == 0 && change.placed == pieces ? 0 : 1;
}

} // namespace orca::cli
