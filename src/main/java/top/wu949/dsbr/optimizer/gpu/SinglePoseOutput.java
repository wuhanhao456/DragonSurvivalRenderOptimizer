package top.wu949.dsbr.optimizer.gpu;

import top.wu949.dsbr.optimizer.compat.IrisBridge;

/** Describes the last single-instance transform in the dispatcher's private output buffer.
 * The draw itself always runs, with the current RenderType and shader. */
final class SinglePoseOutput {
    private StaticMesh mesh;
    private PoseSnapshot pose;
    private long generation;
    private PoseMaterial material;
    private IrisBridge.Attributes attributes;
    private boolean orthographic;

    void remember(StaticMesh mesh, PoseSnapshot pose, PoseMaterial material, IrisBridge.Attributes attributes, boolean orthographic) {
        this.mesh = mesh;
        this.pose = pose;
        this.generation = pose.generation;
        this.material = material;
        this.attributes = attributes;
        this.orthographic = orthographic;
    }

    boolean matches(StaticMesh mesh, PoseSnapshot pose, PoseMaterial material, IrisBridge.Attributes attributes, boolean orthographic) {
        if (this.pose != pose || this.generation != pose.generation || this.mesh != mesh
                || this.orthographic != orthographic || !this.attributes.equals(attributes)) return false;
        if (this.material == material) return true;
        if (this.material != null && material != null) return this.material.equals(material);
        // A base draw reads the captured values. A layer overrides only visible bones.
        // Either can be flushed first by Iris.
        var layer = material != null ? material : this.material;
        for (int i = 0; i < pose.visible.length; i++) {
            if (pose.visible[i] && (pose.colours[i] != layer.colour() || pose.lights[i] != layer.light()
                    || pose.overlays[i] != layer.overlay())) return false;
        }
        return true;
    }

    void clear() {
        mesh = null;
        pose = null;
        material = null;
        attributes = null;
    }
}
