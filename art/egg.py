"""The icon. blender -b --factory-startup -P art/egg.py -- out.png"""
import bpy, bmesh, math, sys
from mathutils import Vector

out = sys.argv[sys.argv.index("--") + 1]
bpy.ops.wm.read_factory_settings(use_empty=True)
sc = bpy.context.scene

def lin(h):
    c = [int(h[i:i + 2], 16) / 255 for i in (0, 2, 4)]
    return [x / 12.92 if x <= 0.04045 else ((x + 0.055) / 1.055) ** 2.4 for x in c] + [1]

def mat(color, rough, coat, sss):
    m = bpy.data.materials.new(color)
    m.use_nodes = True
    p = m.node_tree.nodes["Principled BSDF"]
    p.inputs["Base Color"].default_value = lin(color)
    p.inputs["Roughness"].default_value = rough
    p.inputs["Coat Weight"].default_value = coat
    p.inputs["Coat Roughness"].default_value = 0.04
    p.inputs["Subsurface Weight"].default_value = sss
    p.inputs["Subsurface Scale"].default_value = 0.15
    return m

def obj(bm, m, subsurf=0):
    me = bpy.data.meshes.new("m")
    bm.to_mesh(me)
    bm.free()
    for f in me.polygons:
        f.use_smooth = True
    o = bpy.data.objects.new("o", me)
    me.materials.append(m)
    sc.collection.objects.link(o)
    if subsurf:
        s = o.modifiers.new("s", "SUBSURF")
        s.levels = s.render_levels = subsurf
    return o

# the white: a wobbly outline swept through a soft profile (radius, height)
def edge(a):
    return 1 + 0.16 * math.sin(2 * a + 0.6) + 0.10 * math.sin(3 * a + 2.1) + 0.04 * math.sin(5 * a)

N = 160
profile = [(0.45, 0.17), (0.75, 0.155), (0.9, 0.13), (0.98, 0.085), (1.0, 0.03), (0.97, -0.04)]
bm = bmesh.new()
rings = [[bm.verts.new((math.cos(a) * edge(a) * r, -h, math.sin(a) * edge(a) * r))
          for a in (2 * math.pi * i / N for i in range(N))] for r, h in profile]
top = bm.verts.new((0, -0.17, 0))
for i in range(N):
    j = (i + 1) % N
    bm.faces.new((top, rings[0][j], rings[0][i]))
    for a, b in zip(rings, rings[1:]):
        bm.faces.new((a[i], a[j], b[j], b[i]))
bm.faces.new(rings[-1])
bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
obj(bm, mat("fdfaf0", 0.22, 0.5, 0.3), subsurf=1)

# the yolk
bm = bmesh.new()
bmesh.ops.create_icosphere(bm, subdivisions=6, radius=1)
y = obj(bm, mat("ffa200", 0.16, 1.0, 0.25))
y.location, y.scale = (0.12, -0.20, 0.06), (0.52, 0.36, 0.52)

# orthographic camera, looking slightly down, framed on the egg
cam = bpy.data.cameras.new("c")
cam.type = "ORTHO"
co = bpy.data.objects.new("c", cam)
sc.collection.objects.link(co)
tilt = math.radians(24)
co.location = (0, -8 * math.cos(tilt), 8 * math.sin(tilt))
co.rotation_euler = (math.pi / 2 - tilt, 0, 0)
sc.camera = co
bpy.context.view_layer.update()
dg = bpy.context.evaluated_depsgraph_get()
inv = co.matrix_world.inverted()
pts = []
for o in sc.collection.objects:
    if o.type == "MESH":
        e = o.evaluated_get(dg)
        me = e.to_mesh()
        pts += [inv @ (e.matrix_world @ v.co) for v in me.vertices]
        e.to_mesh_clear()
xs, ys = [p.x for p in pts], [p.y for p in pts]
co.location = co.matrix_world @ Vector(((min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2, 0))
cam.ortho_scale = max(max(xs) - min(xs), max(ys) - min(ys)) * 1.06

def area(loc, power, size, color):
    lamp = bpy.data.lights.new("a", "AREA")
    lamp.energy, lamp.size, lamp.color = power, size, lin(color)[:3]
    o = bpy.data.objects.new("a", lamp)
    o.location = loc
    o.rotation_euler = (-Vector(loc)).to_track_quat("-Z", "Y").to_euler()
    sc.collection.objects.link(o)

area((-3.2, -3.5, 3.6), 210, 2.2, "fff4e8")  # key
area((4.0, -2.0, 0.4), 60, 3.0, "e8f0ff")    # fill
area((1.5, 3.0, 2.5), 130, 2.0, "ffffff")    # rim

world = bpy.data.worlds.new("w")
sc.world = world
world.use_nodes = True
bg = world.node_tree.nodes["Background"]
bg.inputs["Color"].default_value = (0.8, 0.82, 0.86, 1)
bg.inputs["Strength"].default_value = 0.42

sc.render.engine = "CYCLES"
sc.cycles.samples, sc.cycles.use_denoising = 160, True
sc.render.film_transparent = True
sc.render.resolution_x = sc.render.resolution_y = 1024
sc.render.image_settings.file_format = "PNG"
sc.render.image_settings.color_mode = "RGBA"
sc.view_settings.view_transform = "Standard"
sc.render.filepath = out
bpy.ops.render.render(write_still=True)
