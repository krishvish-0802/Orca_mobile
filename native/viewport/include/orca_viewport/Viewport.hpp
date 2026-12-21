#pragma once

#include <array>
#include <cstddef>
#include <map>
#include <memory>
#include <optional>
#include <vector>

namespace libvgcode { struct GCodeInputData; }

namespace orca::viewport {

// Printable area: outline in mm on the XY plane, and the maximum print height.
struct Bed {
    std::vector<std::array<float, 2>> outline;
    float max_height = 0;
};

// What a volume of an object is, as OrcaSlicer's ModelVolumeType: values are
// shared with the bridge (orca_engine::VolumeKind).
enum class VolumeKind : int {
    ModelPart = 0,
    NegativeVolume = 1,
    ParameterModifier = 2,
    SupportBlocker = 3,
    SupportEnforcer = 4,
    SeamCenter = 5,
    SeamLeft = 6,
    SeamRight = 7,
    SeamEnforced = 8,
    SeamBlocked = 9,
    SeamNeutral = 10,
    PaintedModifier = 11,
};

// A run of an object mesh's triangles that belongs to one of its volumes, in
// that volume's coordinates; `transform` (column-major 4x4) places the volume in
// its object.
struct MeshPiece {
    int volume = 0;                  // index in the object's volumes
    VolumeKind kind = VolumeKind::ModelPart;
    std::size_t first_triangle = 0;
    std::size_t triangle_count = 0;
    std::array<float, 16> transform{1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
    int filament = 0;                // 1-based filament it prints with; 0 when not known
};

// An object's triangles: x, y, z per vertex, three vertices per triangle.
// Shared by every instance of the object. `pieces` says which volume each run
// of triangles is; without pieces the whole mesh is one model part in object
// coordinates.
struct PartMesh {
    std::vector<float> positions;
    std::vector<MeshPiece> pieces;
};

// Identifies an instance on the plate: object and instance index, as the engine numbers them.
struct PartRef {
    int object = 0;
    int instance = 0;
    bool operator==(const PartRef& other) const { return object == other.object && instance == other.instance; }
};

// One instance to draw: its object's mesh and its placement, column-major 4x4.
struct Part {
    PartRef ref;
    std::shared_ptr<const PartMesh> mesh;
    std::array<float, 16> transform{};
};

// Painted triangles of one volume, in its own coordinates, by state (what was
// painted: an enforcer, a blocker, a filament...).
struct PaintOverlayMesh {
    struct Run {
        int state = 0;
        std::size_t first_triangle = 0;
        std::size_t triangle_count = 0;
    };
    std::vector<float> positions;
    std::vector<Run> runs;
};

// Tool geometry drawn over the plate (a cut plane and its section, connectors,
// measured features), in world coordinates.
struct Overlay {
    struct Shape {
        std::vector<float> positions;      // x, y, z per vertex
        bool lines = false;                // pairs of vertices; else triples
        std::array<float, 4> color{1, 1, 1, 1};   // alpha < 1 draws it see-through
        bool on_top = false;               // not hidden by the model
        float line_width = 3.f;            // px, for lines
    };
    std::vector<Shape> shapes;
};

// An object split by a cut plane: its parts above the plane drawn in one color,
// below in another, a side that is not kept greyed. `plane` is (a, b, c, d) with
// a x + b y + c z + d > 0 above, in world coordinates.
struct CutView {
    int object = 0;
    std::array<float, 4> plane{0, 0, 1, 0};
    bool keep_above = true;
    bool keep_below = true;
    bool hide_above = false;   // show the cut face: nothing above the plane is drawn
};

// What colors the toolpaths. Values are shared with the app (ToolpathColoring.kt).
enum class ToolpathColoring : int {
    FeatureType = 0,
    Height = 1,
    Width = 2,
    Speed = 3,
    FanSpeed = 4,
    Temperature = 5,
    VolumetricFlowRate = 6,
    LayerTime = 7,
    Filament = 8,
};

// One point of the sliced toolpaths and the move that ends there, as the desktop's
// preview tells it. `role` is libvgcode's EGCodeExtrusionRole; the app names them
// (ToolpathPoint.kt keeps the same order).
struct ToolpathPoint {
    std::array<float, 3> position{0, 0, 0};
    int role = 0;
    bool travel = false;
    float speed = 0;          // mm/s, as set in the G-code
    float actual_speed = 0;   // mm/s, after acceleration
    float flow = 0;           // mm³/s
    float width = 0;          // mm
    float height = 0;         // mm
    float fan = 0;            // %
    float temperature = 0;    // °C
    int layer = 0;            // 0-based
    float layer_z = 0;        // mm
    float layer_time = 0;     // s
    float elapsed = 0;        // s into the print
    int extruder = 0;         // 0-based
};

// The plate view. Rendering methods run on the GL thread; the scene and camera
// methods may be called from any thread and take effect at the next frame.
// World axes follow OrcaSlicer: X right, Y back, Z up, the bed at z = 0.
class Viewport {
public:
    Viewport();
    ~Viewport();
    Viewport(const Viewport&) = delete;
    Viewport& operator=(const Viewport&) = delete;

    // --- GL thread ---
    // A new GL context: (re)create all GPU resources.
    void on_surface_created();
    void on_surface_changed(int width_px, int height_px);
    void draw();

    // --- any thread ---
    void set_bed(Bed bed);
    // The build area by night (a dark backdrop and floor) or by day.
    void set_dark(bool dark);
    // The part of the view not covered by menus (pixels; empty: all of it): the
    // scene centres in it and is framed to it. A new one frames the scene again.
    void set_focus(float left, float top, float right, float bottom);
    // A showcase: the parts printing up from the plate (a glowing layer rising), then
    // standing a moment and fading, the camera turning slowly all the while; switched
    // on again, it starts over. Drawn every frame while on.
    void set_showcase(bool on);
    // Replaces the instances on the plate (and drops a selection that no longer exists).
    void set_parts(std::vector<Part> parts);
    // The next set_parts() frames the camera on them (another plate shown);
    // otherwise only the first parts shown are framed.
    void frame_next_parts();
    // RGBA per filament, filament 1 first: model parts take their filament's
    // colour, as in the desktop. Empty draws them in the plain model colour.
    void set_filament_colours(std::vector<std::array<float, 4>> colours);
    void clear_parts();
    // Moves an instance already on the plate.
    void set_part_transform(const PartRef& ref, const std::array<float, 16>& transform);
    // Highlights one instance, or none.
    void set_selection(std::optional<PartRef> selection);
    // Highlights one volume of the selected instance's object (index in its
    // volumes), or none.
    void set_highlighted_volume(std::optional<int> volume);
    std::optional<PartRef> selection() const;
    // Other instances selected with the selection (a multi-selection): drawn
    // selected, and moved and turned with it.
    void set_group(std::vector<PartRef> group);
    std::vector<PartRef> group() const;

    // The instance under a screen point, nearest first; none if the point hits no part.
    std::optional<PartRef> pick(float x_px, float y_px) const;
    // The volume under a screen point: the nearest volume that is not a part
    // (they are drawn see-through, so one inside a part can be tapped), else the
    // nearest part.
    struct VolumeHit {
        PartRef part;
        int volume = 0;
        VolumeKind kind = VolumeKind::ModelPart;
    };
    std::optional<VolumeHit> pick_volume(float x_px, float y_px) const;
    // Moves a volume within its object (every instance of it shows the change).
    void set_volume_transform(int object, int volume, const std::array<float, 16>& transform);
    std::optional<int> highlighted_volume() const;
    // How far a vertical drag from (x0, y0) to (x1, y1) moves a point at
    // `anchor` (world, mm) up or down: on the upright plane through it facing the camera.
    std::optional<float> vertical_drag(const std::array<float, 3>& anchor, float x0, float y0, float x1, float y1) const;

    // Where a screen point lands on a part, for painting: the triangle hit (index
    // in its volume's mesh) and the hit point and the camera in that volume's
    // own coordinates.
    struct SurfaceHit {
        PartRef part;
        int volume = 0;
        std::size_t triangle = 0;
        std::array<float, 3> hit{};
        std::array<float, 3> camera{};
    };
    std::optional<SurfaceHit> pick_surface(float x_px, float y_px) const;
    // As pick_surface(), on the parts of `object` only and passing through its
    // volume `skip` (a text being dragged over the surface it sits on).
    std::optional<SurfaceHit> pick_surface_of(float x_px, float y_px, int object, int skip) const;
    // Whether the screen point's ray passes through volume `volume` of `part`'s
    // bounds, grown by `margin_mm`: a finger on a text, raised or engraved.
    bool hits_volume(float x_px, float y_px, const PartRef& part, int volume, float margin_mm) const;

    // Paint drawn over a volume of an object (every instance of it); null removes it.
    void set_paint_overlay(int object, int volume, std::shared_ptr<const PaintOverlayMesh> overlay);
    void clear_paint_overlays();
    // Model parts of `object` drawn as other triangles (a texture's relief before
    // it is baked), by volume index, in the volume's coordinates; runs are not
    // used. Picking and painting still use the parts' own meshes. Replaces the
    // previews shown; empty clears them.
    void set_volume_previews(int object, std::map<int, std::shared_ptr<const PaintOverlayMesh>> previews);
    void clear_volume_previews();
    // Colors by painted state, RGBA; states past the end use the last.
    void set_paint_palette(std::vector<std::array<float, 4>> palette);

    // The instance under a screen point and the normal (world, unit) of the face
    // hit there, turned toward the camera.
    struct FaceHit {
        PartRef part;
        std::array<float, 3> normal{};
    };
    std::optional<FaceHit> pick_face(float x_px, float y_px) const;
    // Where a screen point lands on the bed plane (z = 0), if it does.
    std::optional<std::array<float, 2>> bed_point(float x_px, float y_px) const;

    // Tool geometry over the plate; null removes it.
    void set_overlay(std::shared_ptr<const Overlay> overlay);
    // Shapes that belong to the plate rather than a tool (the prime tower),
    // drawn under any tool's overlay; null hides them.
    void set_scene_overlay(std::shared_ptr<const Overlay> overlay);
    // Splits an object's colors by a cut plane, or stops.
    void set_cut_view(std::optional<CutView> view);
    // Where a screen point lands on the plane through `origin` with `normal`
    // (world), if it does, in front of the camera.
    std::optional<std::array<float, 3>> plane_point(float x_px, float y_px, const std::array<float, 3>& origin,
                                                    const std::array<float, 3>& normal) const;
    // The camera's eye and the ray through a screen point (unit), in world coordinates.
    void ray(float x_px, float y_px, std::array<float, 3>& origin, std::array<float, 3>& direction) const;

    // Sliced toolpaths, drawn instead of the model while set. Shared: the caller
    // may keep its copy, nothing here modifies it.
    void set_toolpaths(std::shared_ptr<const libvgcode::GCodeInputData> toolpaths);
    void clear_toolpaths();
    // Shows toolpath layers first..last (0-based, inclusive).
    void set_layer_range(std::size_t first, std::size_t last);
    void set_toolpath_coloring(ToolpathColoring coloring);
    // How far through the top shown layer's moves to show, 0..1 (1: the whole layer).
    void set_move_position(float fraction);
    // The move the shown print ends at while the move position is short of its layer's
    // end, if it changed since the last call (`changed`); nothing once it's back at the end.
    std::optional<ToolpathPoint> take_current_move(bool& changed);
    // The extrusion under a screen point, marked on the plate until cleared or the view of
    // the toolpaths changes. GL thread only: it reads the uploaded toolpaths.
    std::optional<ToolpathPoint> pick_toolpath(float x_px, float y_px);
    void clear_toolpath_pick();

    // Gestures, in screen pixels.
    void orbit(float dx_px, float dy_px);
    void pan(float dx_px, float dy_px);
    void zoom(float factor, float focus_x_px, float focus_y_px);
    // Frames the toolpaths or the model if shown, else the bed.
    void fit();
    // Whether a gesture is moving the camera or the layers shown: the toolpaths are drawn
    // lighter meanwhile, their outside only and as lines, and whole again once it stops.
    void set_camera_moving(bool moving);

private:
    struct Impl;
    std::unique_ptr<Impl> m_impl;
};

} // namespace orca::viewport
