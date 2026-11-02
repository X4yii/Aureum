package com.aureum.features.entitymodels.cem.render;

import com.aureum.features.entitymodels.cem.model.CemModelDefinition;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.client.renderer.BufferBuilder;

public final class CemUvModelBox extends ModelBox {
    private final TexturedQuad[] customQuads;

    public CemUvModelBox(
            ModelRenderer renderer,
            float x, float y, float z,
            float dx, float dy, float dz,
            float delta,
            int texWidth, int texHeight,
            CemModelDefinition.FaceUv uvNorth,
            CemModelDefinition.FaceUv uvSouth,
            CemModelDefinition.FaceUv uvEast,
            CemModelDefinition.FaceUv uvWest,
            CemModelDefinition.FaceUv uvUp,
            CemModelDefinition.FaceUv uvDown,
            boolean mirrorU,
            boolean mirrorV
    ) {
        super(renderer, 0, 0, x, y, z, Math.max(0, Math.round(dx)), Math.max(0, Math.round(dy)), Math.max(0, Math.round(dz)), delta, false);
        float x1 = x - delta;
        float y1 = y - delta;
        float z1 = z - delta;
        float x2 = x + dx + delta;
        float y2 = y + dy + delta;
        float z2 = z + dz + delta;

        if (mirrorU) {
            float tmp = x2;
            x2 = x1;
            x1 = tmp;
        }

        PositionTextureVertex v000 = new PositionTextureVertex(x1, y1, z1, 0.0f, 0.0f);
        PositionTextureVertex v100 = new PositionTextureVertex(x2, y1, z1, 0.0f, 8.0f);
        PositionTextureVertex v110 = new PositionTextureVertex(x2, y2, z1, 8.0f, 8.0f);
        PositionTextureVertex v010 = new PositionTextureVertex(x1, y2, z1, 8.0f, 0.0f);
        PositionTextureVertex v001 = new PositionTextureVertex(x1, y1, z2, 0.0f, 0.0f);
        PositionTextureVertex v101 = new PositionTextureVertex(x2, y1, z2, 0.0f, 8.0f);
        PositionTextureVertex v111 = new PositionTextureVertex(x2, y2, z2, 8.0f, 8.0f);
        PositionTextureVertex v011 = new PositionTextureVertex(x1, y2, z2, 8.0f, 0.0f);

        TexturedQuad[] quads = new TexturedQuad[6];
        quads[0] = makeQuad(new PositionTextureVertex[]{v101, v100, v110, v111}, uvWest, texWidth, texHeight, false, mirrorV);
        quads[1] = makeQuad(new PositionTextureVertex[]{v000, v001, v011, v010}, uvEast, texWidth, texHeight, false, mirrorV);
        quads[2] = makeQuad(new PositionTextureVertex[]{v101, v001, v000, v100}, uvUp, texWidth, texHeight, true, mirrorV);
        quads[3] = makeQuad(new PositionTextureVertex[]{v110, v010, v011, v111}, uvDown, texWidth, texHeight, true, mirrorV);
        quads[4] = makeQuad(new PositionTextureVertex[]{v100, v000, v010, v110}, uvNorth, texWidth, texHeight, false, mirrorV);
        quads[5] = makeQuad(new PositionTextureVertex[]{v001, v101, v111, v011}, uvSouth, texWidth, texHeight, false, mirrorV);

        if (mirrorU) {
            for (TexturedQuad q : quads) {
                if (q != null) {
                    q.flipFace();
                }
            }
        }
        this.customQuads = quads;
    }

    private static TexturedQuad makeQuad(
            PositionTextureVertex[] verts,
            CemModelDefinition.FaceUv uv,
            float texW,
            float texH,
            boolean flipUv,
            boolean mirrorV
    ) {
        if (uv == null) {
            return null;
        }
        float u1 = uv.u1() / texW;
        float v1 = uv.v1() / texH;
        float u2 = uv.u2() / texW;
        float v2 = uv.v2() / texH;
        if (mirrorV) {
            float tmpV = v1;
            v1 = v2;
            v2 = tmpV;
        }
        if (flipUv) {
            float tmpU = u1;
            u1 = u2;
            u2 = tmpU;
            float tmpV = v1;
            v1 = v2;
            v2 = tmpV;
        }
        TexturedQuad quad = new TexturedQuad(verts);
        quad.vertexPositions[0] = verts[0].setTexturePosition(u2, v1);
        quad.vertexPositions[1] = verts[1].setTexturePosition(u1, v1);
        quad.vertexPositions[2] = verts[2].setTexturePosition(u1, v2);
        quad.vertexPositions[3] = verts[3].setTexturePosition(u2, v2);
        return quad;
    }

    public TexturedQuad getQuad(int index) {
        return customQuads[index];
    }

    @Override
    public void render(BufferBuilder renderer, float scale) {
        for (TexturedQuad q : customQuads) {
            if (q != null) {
                q.draw(renderer, scale);
            }
        }
    }
}
