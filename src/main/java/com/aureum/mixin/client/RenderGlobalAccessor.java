package com.aureum.mixin.client;

import net.minecraft.client.renderer.DestroyBlockProgress;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.ViewFrustum;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.vertex.VertexBuffer;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.client.shader.ShaderGroup;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.Map;
import java.util.Set;

@Mixin(RenderGlobal.class)
public interface RenderGlobalAccessor {
    @Accessor("setTileEntities")
    Set<TileEntity> getSetTileEntities();

    @Accessor("setLightUpdates")
    Set<BlockPos> getSetLightUpdates();

    @Accessor("damagedBlocks")
    Map<Integer, DestroyBlockProgress> getDamagedBlocks();

    @Accessor("entityOutlineFramebuffer")
    Framebuffer getEntityOutlineFramebuffer();

    @Accessor("entityOutlineShader")
    ShaderGroup getEntityOutlineShader();

    @Invoker("isRenderEntityOutlines")
    boolean invokeIsRenderEntityOutlines();

    @Accessor("viewFrustum")
    ViewFrustum getViewFrustum();

    @Accessor("renderDispatcher")
    ChunkRenderDispatcher getRenderDispatcher();

    @Accessor("renderDispatcher")
    void setRenderDispatcher(ChunkRenderDispatcher value);

    @Accessor("renderDistanceChunks")
    void setRenderDistanceChunks(int value);

    @Accessor("skyVBO")
    VertexBuffer getSkyVBO();

    @Accessor("sky2VBO")
    VertexBuffer getSky2VBO();

    @Accessor("glSkyList")
    int getGlSkyList();

    @Accessor("glSkyList2")
    int getGlSkyList2();

    @Accessor("countEntitiesTotal")
    void setCountEntitiesTotal(int value);

    @Accessor("countEntitiesRendered")
    void setCountEntitiesRendered(int value);

    @Accessor("countEntitiesHidden")
    void setCountEntitiesHidden(int value);
}
