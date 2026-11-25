package com.aureum.api;

import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.RenderPassType;

@AureumExperimentalApi
public interface IRenderExtension {
    default void onPreRenderPass(RenderPassType pass, CameraState camera) {
    }

    default void onPostRenderPass(RenderPassType pass, CameraState camera) {
    }
}
