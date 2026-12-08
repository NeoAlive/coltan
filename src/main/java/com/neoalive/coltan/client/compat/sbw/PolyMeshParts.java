package com.neoalive.coltan.client.compat.sbw;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.neoalive.coltan.debug.ColtanDebug;
import com.wf.gemrender.gltf.GemRenderPartsModel;
import com.wf.gemrender.gltf.MeshGeometry;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.RigidMesh;
import com.wf.gemrender.gltf.skin.VertexSkinning;
import com.wf.gemrender.texture.SpriteUv;
import dev.engine_room.flywheel.api.model.Model;
import dev.engine_room.flywheel.lib.model.SimpleModel;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Adds a geo's {@code poly_mesh} bones to a GemRender parts model, which skips them. Decoding
 * follows SimpleBedrockModel's BedrockPolyMesh; vertices go into the owning part's root space the
 * way GemRender places cubes, and reuse that model's Flywheel materials.
 */
final class PolyMeshParts {
    private PolyMeshParts() {}

    static GemRenderPartsModel augment(GemRenderPartsModel model, ResourceLocation geo) {
        JsonObject root = BoneInference.readJson(geo);
        JsonObject geometry = root == null ? null : BoneInference.firstGeometry(root);
        if (geometry == null) {
            return model;
        }
        List<Model.ConfiguredMesh> template = template(model);
        if (template == null) {
            return model;
        }
        JsonObject description =
                geometry.has("description") ? geometry.getAsJsonObject("description") : null;
        float texWidth = dimension(description, "texture_width", "texturewidth", geometry);
        float texHeight = dimension(description, "texture_height", "textureheight", geometry);

        NodeTable table = model.layout().nodeTable();
        float[] rest = table.newScratch();
        table.resetToRest(rest);
        int[] parents = table.parentSlots();
        List<GemRenderPartsModel.Part> parts = new ArrayList<>(model.parts());
        int added = 0;

        for (JsonElement element : BoneInference.array(geometry, "bones")) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject bone = element.getAsJsonObject();
            if (!bone.has("poly_mesh") || !bone.get("poly_mesh").isJsonObject()) {
                continue;
            }
            String name = bone.has("name") ? bone.get("name").getAsString() : null;
            int slot = name == null ? -1 : table.slotOfName(name);
            if (slot < 0 || slot >= model.slotToPart().length) {
                continue;
            }
            int partIndex = model.slotToPart()[slot];
            GemRenderPartsModel.Part part = parts.get(partIndex);

            // Rest chain from the part's root bone down to this bone, as GemRender places cubes.
            Matrix4f placement = new Matrix4f();
            Matrix4f local = new Matrix4f();
            for (int s = slot; s >= 0 && s != part.rootSlot(); s = parents[s]) {
                table.localTransform(rest, s, local);
                placement.mulLocal(local);
            }

            MeshGeometry mesh =
                    decode(
                            bone.getAsJsonObject("poly_mesh"),
                            vec(bone, "pivot"),
                            texWidth,
                            texHeight,
                            placement);
            if (mesh == null) {
                continue;
            }
            RigidMesh rigid = new RigidMesh(mesh);
            List<Model.ConfiguredMesh> meshes = new ArrayList<>();
            if (part.model() != null) {
                meshes.addAll(part.model().meshes());
            }
            for (Model.ConfiguredMesh configured : template) {
                meshes.add(new Model.ConfiguredMesh(configured.material(), rigid));
            }
            parts.set(
                    partIndex,
                    new GemRenderPartsModel.Part(
                            part.name(),
                            part.rootSlot(),
                            part.parent(),
                            part.toParent(),
                            new SimpleModel(meshes)));
            added++;
        }
        if (added == 0) {
            return model;
        }
        ColtanDebug.once(
                ColtanDebug.Cat.VEHICLE,
                "poly-mesh-" + geo,
                "%s: added %d poly_mesh bone(s) GemRender skipped",
                geo,
                added);
        return new GemRenderPartsModel(
                parts,
                model.layout(),
                model.slotToPart(),
                model.animations(),
                model.boundingSphere(),
                model.meshCount() + added,
                model.textures());
    }

    /** Materials of the first drawable part: same texture and alpha mode as GemRender's cubes. */
    private static List<Model.ConfiguredMesh> template(GemRenderPartsModel model) {
        for (GemRenderPartsModel.Part part : model.parts()) {
            if (part.model() != null && !part.model().meshes().isEmpty()) {
                return part.model().meshes();
            }
        }
        return null;
    }

    private static MeshGeometry decode(
            JsonObject polyMesh, float[] pivot, float texW, float texH, Matrix4f placement) {
        float[][] positions = table(polyMesh, "positions");
        float[][] normals = table(polyMesh, "normals");
        float[][] uvs = table(polyMesh, "uvs");
        boolean normalized =
                polyMesh.has("normalized_uvs") && polyMesh.get("normalized_uvs").getAsBoolean();
        JsonElement polys = polyMesh.get("polys");
        if (positions == null || polys == null || polys.isJsonNull()) {
            return null;
        }

        Builder out = new Builder(placement);
        if (polys.isJsonArray()) {
            for (JsonElement poly : polys.getAsJsonArray()) {
                if (!poly.isJsonArray()) {
                    continue;
                }
                List<float[]> polygon = new ArrayList<>();
                for (JsonElement corner : poly.getAsJsonArray()) {
                    if (!corner.isJsonArray() || corner.getAsJsonArray().isEmpty()) {
                        continue;
                    }
                    JsonArray ix = corner.getAsJsonArray();
                    int p = ix.get(0).getAsInt();
                    int n = ix.size() > 1 ? ix.get(1).getAsInt() : p;
                    int u = ix.size() > 2 ? ix.get(2).getAsInt() : p;
                    polygon.add(
                            vertex(
                                    positions,
                                    normals,
                                    uvs,
                                    p,
                                    n,
                                    u,
                                    pivot,
                                    normalized,
                                    texW,
                                    texH));
                }
                if (polygon.size() > 1
                        && samePosition(polygon.get(0), polygon.get(polygon.size() - 1))) {
                    polygon.remove(polygon.size() - 1);
                }
                out.polygon(polygon);
            }
        } else if (polys.isJsonPrimitive()) {
            String mode = polys.getAsString();
            int stride = "tri_list".equals(mode) ? 3 : "quad_list".equals(mode) ? 4 : 0;
            for (int i = 0; stride > 0 && i + stride - 1 < positions.length; i += stride) {
                List<float[]> polygon = new ArrayList<>(stride);
                for (int j = 0; j < stride; j++) {
                    polygon.add(
                            vertex(
                                    positions,
                                    normals,
                                    uvs,
                                    i + j,
                                    i + j,
                                    i + j,
                                    pivot,
                                    normalized,
                                    texW,
                                    texH));
                }
                out.polygon(polygon);
            }
        }
        return out.build();
    }

    /** x, y, z (bone local, blocks), nx, ny, nz (0 when absent), u, v. */
    private static float[] vertex(
            float[][] positions,
            float[][] normals,
            float[][] uvs,
            int p,
            int n,
            int u,
            float[] pivot,
            boolean normalized,
            float texW,
            float texH) {
        float[] pos = at(positions, p);
        float[] out = new float[8];
        out[0] = (pivot[0] - get(pos, 0)) / 16.0f;
        out[1] = (get(pos, 1) - pivot[1]) / 16.0f;
        out[2] = (get(pos, 2) - pivot[2]) / 16.0f;
        float[] normal = at(normals, n);
        if (normal.length >= 3) {
            Vector3f v = new Vector3f(-normal[0], normal[1], normal[2]);
            if (v.lengthSquared() > 1.0e-12f) {
                v.normalize();
                out[3] = v.x;
                out[4] = v.y;
                out[5] = v.z;
            }
        }
        float[] uv = at(uvs, u);
        if (uv.length >= 2) {
            float uu = uv[0];
            float vv = uv[1];
            if (!normalized) {
                uu = texW == 0.0f ? 0.0f : uu / texW;
                vv = texH == 0.0f ? 0.0f : vv / texH;
            }
            out[6] = uu;
            out[7] = 1.0f - vv;
        }
        return out;
    }

    private static boolean samePosition(float[] a, float[] b) {
        return Math.abs(a[0] - b[0]) < 1.0e-6f
                && Math.abs(a[1] - b[1]) < 1.0e-6f
                && Math.abs(a[2] - b[2]) < 1.0e-6f;
    }

    private static final class Builder {
        private final Matrix4f placement;
        private final List<float[]> vertices = new ArrayList<>();

        Builder(Matrix4f placement) {
            this.placement = placement;
        }

        void polygon(List<float[]> polygon) {
            if (polygon.size() == 4) {
                triangle(polygon.get(0), polygon.get(1), polygon.get(2));
                triangle(polygon.get(2), polygon.get(3), polygon.get(0));
            } else {
                for (int i = 1; i + 1 < polygon.size(); i++) {
                    triangle(polygon.get(0), polygon.get(i), polygon.get(i + 1));
                }
            }
        }

        private void triangle(float[] a, float[] b, float[] c) {
            if (samePosition(a, b) || samePosition(b, c) || samePosition(c, a)) {
                return;
            }
            Vector3f face =
                    new Vector3f(b[0] - a[0], b[1] - a[1], b[2] - a[2])
                            .cross(c[0] - a[0], c[1] - a[1], c[2] - a[2]);
            if (face.lengthSquared() < 1.0e-12f) {
                face.set(0.0f, 1.0f, 0.0f);
            } else {
                face.normalize();
            }
            for (float[] v : new float[][] {a, b, c}) {
                float[] copy = v.clone();
                if (copy[3] == 0.0f && copy[4] == 0.0f && copy[5] == 0.0f) {
                    copy[3] = face.x;
                    copy[4] = face.y;
                    copy[5] = face.z;
                }
                vertices.add(copy);
            }
        }

        MeshGeometry build() {
            int count = vertices.size();
            if (count == 0) {
                return null;
            }
            float[] positions = new float[count * 3];
            float[] normals = new float[count * 3];
            float[] texCoords = new float[count * 2];
            int[] indices = new int[count];
            Vector3f scratch = new Vector3f();
            for (int i = 0; i < count; i++) {
                float[] v = vertices.get(i);
                placement.transformPosition(scratch.set(v[0], v[1], v[2]));
                positions[i * 3] = scratch.x;
                positions[i * 3 + 1] = scratch.y;
                positions[i * 3 + 2] = scratch.z;
                placement.transformDirection(scratch.set(v[3], v[4], v[5])).normalize();
                normals[i * 3] = scratch.x;
                normals[i * 3 + 1] = scratch.y;
                normals[i * 3 + 2] = scratch.z;
                texCoords[i * 2] = v[6];
                texCoords[i * 2 + 1] = v[7];
                indices[i] = i;
            }
            return MeshGeometry.of(
                    positions,
                    normals,
                    texCoords,
                    indices,
                    VertexSkinning.rigid(count, 0),
                    SpriteUv.IDENTITY,
                    0);
        }
    }

    private static float[][] table(JsonObject json, String key) {
        JsonElement value = json.get(key);
        if (value == null || !value.isJsonArray()) {
            return null;
        }
        JsonArray rows = value.getAsJsonArray();
        float[][] out = new float[rows.size()][];
        for (int i = 0; i < rows.size(); i++) {
            JsonElement row = rows.get(i);
            if (!row.isJsonArray()) {
                out[i] = new float[0];
                continue;
            }
            JsonArray values = row.getAsJsonArray();
            out[i] = new float[values.size()];
            for (int j = 0; j < values.size(); j++) {
                out[i][j] = values.get(j).getAsFloat();
            }
        }
        return out;
    }

    private static float[] at(float[][] rows, int index) {
        return rows != null && index >= 0 && index < rows.length && rows[index] != null
                ? rows[index]
                : new float[0];
    }

    private static float get(float[] values, int index) {
        return index < values.length ? values[index] : 0.0f;
    }

    private static float[] vec(JsonObject json, String key) {
        float[] out = new float[3];
        JsonElement value = json.get(key);
        if (value != null && value.isJsonArray()) {
            JsonArray array = value.getAsJsonArray();
            for (int i = 0; i < 3 && i < array.size(); i++) {
                out[i] = array.get(i).getAsFloat();
            }
        }
        return out;
    }

    private static float dimension(
            JsonObject description, String key, String legacy, JsonObject geometry) {
        for (JsonObject holder : new JsonObject[] {description, geometry}) {
            if (holder == null) {
                continue;
            }
            for (String name : new String[] {key, legacy}) {
                if (holder.has(name)) {
                    return holder.get(name).getAsFloat();
                }
            }
        }
        return 0.0f;
    }
}
