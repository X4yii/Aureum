package com.aureum.features.ctm;

import com.aureum.engine.meshing.WorldSlice;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;
import net.minecraft.world.biome.Biome;

import java.util.List;

public final class CtmEvaluator {
    private static final int BIT_LEFT = 1;
    private static final int BIT_RIGHT = 2;
    private static final int BIT_DOWN = 4;
    private static final int BIT_UP = 8;
    private static final int BIT_UP_LEFT = 16;
    private static final int BIT_UP_RIGHT = 32;
    private static final int BIT_DOWN_LEFT = 64;
    private static final int BIT_DOWN_RIGHT = 128;

    private static final int[][] FACE_AXES = new int[6][];
    private static final int[] CTM47_TABLE = buildCtm47Table();

    static {
        FACE_AXES[EnumFacing.DOWN.getIndex()] = new int[]{1, 0, 0, 0, 0, 1};
        FACE_AXES[EnumFacing.UP.getIndex()] = new int[]{1, 0, 0, 0, 0, 1};
        FACE_AXES[EnumFacing.NORTH.getIndex()] = new int[]{-1, 0, 0, 0, -1, 0};
        FACE_AXES[EnumFacing.SOUTH.getIndex()] = new int[]{1, 0, 0, 0, -1, 0};
        FACE_AXES[EnumFacing.WEST.getIndex()] = new int[]{0, 0, 1, 0, -1, 0};
        FACE_AXES[EnumFacing.EAST.getIndex()] = new int[]{0, 0, -1, 0, -1, 0};
    }

    private CtmEvaluator() {
    }

    public static TextureAtlasSprite evaluate(
            WorldSlice slice,
            IBlockState state,
            int lx, int ly, int lz,
            int wx, int wy, int wz,
            EnumFacing face,
            TextureAtlasSprite originalSprite
    ) {
        return resolveSprite(CtmRegistry.getInstance().getSnapshot(), slice, lx, ly, lz, wx, wy, wz, state, face, originalSprite);
    }

    public static TextureAtlasSprite resolveSprite(
            CtmRegistry.CtmSnapshot snapshot,
            WorldSlice slice,
            int lx, int ly, int lz,
            int wx, int wy, int wz,
            IBlockState state,
            EnumFacing face,
            TextureAtlasSprite originalSprite
    ) {
        if (snapshot == null || !snapshot.hasRules() || face == null || originalSprite == null) {
            return null;
        }
        List<CtmRule> candidates = snapshot.getCandidateRules(state.getBlock(), originalSprite.getIconName());
        if (candidates.isEmpty()) {
            return null;
        }
        Biome biome = slice.getBiomeRaw(WorldSlice.biomeIndex(lx, lz));
        for (int i = 0, n = candidates.size(); i < n; i++) {
            CtmRule rule = candidates.get(i);
            if (!rule.matchesFace(face) || !rule.matchesHeight(wy) || !rule.matchesBiome(biome)) {
                continue;
            }
            if (rule.blockMatchers.length > 0 && !rule.matchesBlockState(state)) {
                continue;
            }
            TextureAtlasSprite resolved = evaluateRule(rule, slice, lx, ly, lz, wx, wy, wz, state, face);
            if (resolved != null) {
                return resolved;
            }
        }
        return null;
    }

    public static int mapMaskToCtm47(int mask) {
        return CTM47_TABLE[mask & 0xFF];
    }

    public static int selectRandomIndex(CtmRule rule, int wx, int wy, int wz, EnumFacing face) {
        int faceSalt = switch (rule.symmetryMode) {
            case ALL -> 0;
            case OPPOSITE -> face.getAxis().ordinal();
            case NONE -> face.getIndex();
        };
        int count = rule.sprites.length > 0 ? rule.sprites.length : rule.tileLocations.length;
        return selectRandomIndex(wx, wy, wz, faceSalt, count, rule.weights, rule.totalWeight);
    }

    public static int selectRepeatIndex(CtmRule rule, int wx, int wy, int wz, EnumFacing face) {
        int count = rule.sprites.length > 0 ? rule.sprites.length : rule.tileLocations.length;
        return selectRepeatIndex(wx, wy, wz, face, rule.width, rule.height, count);
    }

    private static TextureAtlasSprite evaluateRule(
            CtmRule rule,
            WorldSlice slice,
            int lx, int ly, int lz,
            int wx, int wy, int wz,
            IBlockState state,
            EnumFacing face
    ) {
        if (rule.sprites.length == 0) {
            return null;
        }
        return switch (rule.method) {
            case CTM, CTM_COMPACT -> evalCtm47(rule, slice, lx, ly, lz, state, face);
            case HORIZONTAL -> evalHorizontal(rule, slice, lx, ly, lz, state, face);
            case VERTICAL -> evalVertical(rule, slice, lx, ly, lz, state, face);
            case HORIZONTAL_VERTICAL -> evalHorizontalVertical(rule, slice, lx, ly, lz, state, face);
            case VERTICAL_HORIZONTAL -> evalVerticalHorizontal(rule, slice, lx, ly, lz, state, face);
            case TOP -> evalTop(rule, slice, lx, ly, lz, state, face);
            case RANDOM -> rule.sprites[selectRandomIndex(rule, wx, wy, wz, face)];
            case REPEAT -> rule.sprites[selectRepeatIndex(rule, wx, wy, wz, face)];
            case FIXED -> rule.sprites[0];
        };
    }

    private static TextureAtlasSprite evalCtm47(
            CtmRule rule, WorldSlice slice, int lx, int ly, int lz, IBlockState state, EnumFacing face
    ) {
        if (rule.sprites.length < 47) {
            return null;
        }
        int[] axes = FACE_AXES[face.getIndex()];
        int ux = axes[0], uy = axes[1], uz = axes[2];
        int vx = axes[3], vy = axes[4], vz = axes[5];

        boolean left = isConnected(rule, slice, lx - ux, ly - uy, lz - uz, state);
        boolean right = isConnected(rule, slice, lx + ux, ly + uy, lz + uz, state);
        boolean up = isConnected(rule, slice, lx - vx, ly - vy, lz - vz, state);
        boolean down = isConnected(rule, slice, lx + vx, ly + vy, lz + vz, state);

        int mask = 0;
        if (left) mask |= BIT_LEFT;
        if (right) mask |= BIT_RIGHT;
        if (down) mask |= BIT_DOWN;
        if (up) mask |= BIT_UP;
        if (left && up && isConnected(rule, slice, lx - ux - vx, ly - uy - vy, lz - uz - vz, state)) mask |= BIT_UP_LEFT;
        if (right && up && isConnected(rule, slice, lx + ux - vx, ly + uy - vy, lz + uz - vz, state)) mask |= BIT_UP_RIGHT;
        if (left && down && isConnected(rule, slice, lx - ux + vx, ly - uy + vy, lz - uz + vz, state)) mask |= BIT_DOWN_LEFT;
        if (right && down && isConnected(rule, slice, lx + ux + vx, ly + uy + vy, lz + uz + vz, state)) mask |= BIT_DOWN_RIGHT;

        int idx = mapMaskToCtm47(mask);
        return idx < rule.sprites.length ? rule.sprites[idx] : null;
    }

    private static int linearIndex(boolean a, boolean b) {
        if (a && b) return 1;
        if (a) return 2;
        if (b) return 0;
        return 3;
    }

    private static TextureAtlasSprite evalHorizontal(
            CtmRule rule, WorldSlice slice, int lx, int ly, int lz, IBlockState state, EnumFacing face
    ) {
        if (rule.sprites.length < 4) {
            return null;
        }
        int[] axes = FACE_AXES[face.getIndex()];
        int ux = axes[0], uy = axes[1], uz = axes[2];
        boolean left = isConnected(rule, slice, lx - ux, ly - uy, lz - uz, state);
        boolean right = isConnected(rule, slice, lx + ux, ly + uy, lz + uz, state);
        return rule.sprites[linearIndex(left, right)];
    }

    private static TextureAtlasSprite evalVertical(
            CtmRule rule, WorldSlice slice, int lx, int ly, int lz, IBlockState state, EnumFacing face
    ) {
        if (rule.sprites.length < 4) {
            return null;
        }
        int[] axes = FACE_AXES[face.getIndex()];
        int vx = axes[3], vy = axes[4], vz = axes[5];
        boolean up = isConnected(rule, slice, lx - vx, ly - vy, lz - vz, state);
        boolean down = isConnected(rule, slice, lx + vx, ly + vy, lz + vz, state);
        return rule.sprites[linearIndex(down, up)];
    }

    private static TextureAtlasSprite evalHorizontalVertical(
            CtmRule rule, WorldSlice slice, int lx, int ly, int lz, IBlockState state, EnumFacing face
    ) {
        if (rule.sprites.length < 7) {
            return evalHorizontal(rule, slice, lx, ly, lz, state, face);
        }
        int[] axes = FACE_AXES[face.getIndex()];
        int ux = axes[0], uy = axes[1], uz = axes[2];
        int vx = axes[3], vy = axes[4], vz = axes[5];
        boolean left = isConnected(rule, slice, lx - ux, ly - uy, lz - uz, state);
        boolean right = isConnected(rule, slice, lx + ux, ly + uy, lz + uz, state);
        if (left || right) {
            return rule.sprites[linearIndex(left, right)];
        }
        boolean up = isConnected(rule, slice, lx - vx, ly - vy, lz - vz, state);
        boolean down = isConnected(rule, slice, lx + vx, ly + vy, lz + vz, state);
        if (up && down) {
            return rule.sprites[5];
        }
        if (down) {
            return rule.sprites[4];
        }
        if (up) {
            return rule.sprites[6];
        }
        return rule.sprites[3];
    }

    private static TextureAtlasSprite evalVerticalHorizontal(
            CtmRule rule, WorldSlice slice, int lx, int ly, int lz, IBlockState state, EnumFacing face
    ) {
        if (rule.sprites.length < 7) {
            return evalVertical(rule, slice, lx, ly, lz, state, face);
        }
        int[] axes = FACE_AXES[face.getIndex()];
        int ux = axes[0], uy = axes[1], uz = axes[2];
        int vx = axes[3], vy = axes[4], vz = axes[5];
        boolean up = isConnected(rule, slice, lx - vx, ly - vy, lz - vz, state);
        boolean down = isConnected(rule, slice, lx + vx, ly + vy, lz + vz, state);
        if (up || down) {
            return rule.sprites[linearIndex(down, up)];
        }
        boolean left = isConnected(rule, slice, lx - ux, ly - uy, lz - uz, state);
        boolean right = isConnected(rule, slice, lx + ux, ly + uy, lz + uz, state);
        if (left && right) {
            return rule.sprites[5];
        }
        if (right) {
            return rule.sprites[4];
        }
        if (left) {
            return rule.sprites[6];
        }
        return rule.sprites[3];
    }

    private static TextureAtlasSprite evalTop(
            CtmRule rule, WorldSlice slice, int lx, int ly, int lz, IBlockState state, EnumFacing face
    ) {
        if (face == EnumFacing.UP || face == EnumFacing.DOWN) {
            return null;
        }
        return isConnected(rule, slice, lx, ly + 1, lz, state) ? rule.sprites[0] : null;
    }

    public static int selectRandomIndex(int wx, int wy, int wz, int faceSalt, int count, int[] weights, int totalWeight) {
        if (count <= 1) {
            return 0;
        }
        int h = wx * 374761393 + wy * 668265263 + wz * 2147483647 + faceSalt * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        int positive = (h ^ (h >>> 16)) & 0x7FFFFFFF;
        if (weights == null || totalWeight <= 0) {
            return positive % count;
        }
        int pick = positive % totalWeight;
        int acc = 0;
        for (int i = 0; i < count; i++) {
            acc += Math.max(1, weights[i]);
            if (pick < acc) {
                return i;
            }
        }
        return count - 1;
    }

    public static int selectRepeatIndex(int wx, int wy, int wz, EnumFacing face, int width, int height, int tileCount) {
        int u;
        int v;
        switch (face) {
            case DOWN, UP -> {
                u = wx;
                v = wz;
            }
            case NORTH -> {
                u = -wx - 1;
                v = -wy;
            }
            case SOUTH -> {
                u = wx;
                v = -wy;
            }
            case WEST -> {
                u = wz;
                v = -wy;
            }
            case EAST -> {
                u = -wz - 1;
                v = -wy;
            }
            default -> {
                u = wx;
                v = wy;
            }
        }
        int w = Math.max(1, width);
        int h = Math.max(1, height);
        int tu = Math.floorMod(u, w);
        int tv = Math.floorMod(v, h);
        int idx = tv * w + tu;
        return tileCount > 0 ? Math.floorMod(idx, tileCount) : 0;
    }

    private static boolean isConnected(CtmRule rule, WorldSlice slice, int lx, int ly, int lz, IBlockState originState) {
        if (!WorldSlice.inBounds(lx, ly, lz)) {
            return false;
        }
        IBlockState neighbor = slice.getBlockStateRaw(WorldSlice.index(lx, ly, lz));
        if (neighbor == null) {
            return false;
        }
        return switch (rule.connectMode) {
            case BLOCK -> neighbor.getBlock() == originState.getBlock();
            case STATE -> neighbor.equals(originState);
            case MATERIAL -> neighbor.getMaterial() == originState.getMaterial();
            case TILE -> neighbor.equals(originState)
                    || (neighbor.getBlock() == originState.getBlock() && rule.matchesBlockState(neighbor));
        };
    }

    private static int[] buildCtm47Table() {
        int[] table = new int[256];
        for (int raw = 0; raw < 256; raw++) {
            boolean l = (raw & BIT_LEFT) != 0;
            boolean r = (raw & BIT_RIGHT) != 0;
            boolean d = (raw & BIT_DOWN) != 0;
            boolean u = (raw & BIT_UP) != 0;
            boolean ul = l && u && (raw & BIT_UP_LEFT) != 0;
            boolean ur = r && u && (raw & BIT_UP_RIGHT) != 0;
            boolean dl = l && d && (raw & BIT_DOWN_LEFT) != 0;
            boolean dr = r && d && (raw & BIT_DOWN_RIGHT) != 0;

            int card = raw & 0x0F;
            int tile = switch (card) {
                case 0 -> 0;
                case BIT_RIGHT -> 1;
                case BIT_LEFT | BIT_RIGHT -> 2;
                case BIT_LEFT -> 3;
                case BIT_DOWN -> 12;
                case BIT_DOWN | BIT_UP -> 24;
                case BIT_UP -> 36;
                case BIT_RIGHT | BIT_DOWN -> dr ? 13 : 4;
                case BIT_LEFT | BIT_DOWN -> dl ? 15 : 5;
                case BIT_RIGHT | BIT_UP -> ur ? 37 : 16;
                case BIT_LEFT | BIT_UP -> ul ? 39 : 17;
                case BIT_LEFT | BIT_RIGHT | BIT_DOWN -> (dl && dr) ? 14 : (dl ? 7 : (dr ? 8 : 6));
                case BIT_LEFT | BIT_RIGHT | BIT_UP -> (ul && ur) ? 38 : (ul ? 31 : (ur ? 32 : 30));
                case BIT_RIGHT | BIT_DOWN | BIT_UP -> (ur && dr) ? 25 : (ur ? 19 : (dr ? 20 : 18));
                case BIT_LEFT | BIT_DOWN | BIT_UP -> (ul && dl) ? 27 : (ul ? 22 : (dl ? 23 : 21));
                case BIT_LEFT | BIT_RIGHT | BIT_DOWN | BIT_UP -> {
                    int c = (ul ? 1 : 0) | (ur ? 2 : 0) | (dl ? 4 : 0) | (dr ? 8 : 0);
                    yield switch (c) {
                        case 0 -> 46;
                        case 1 -> 44;
                        case 2 -> 45;
                        case 4 -> 42;
                        case 8 -> 43;
                        case 3 -> 33;
                        case 12 -> 28;
                        case 5 -> 29;
                        case 10 -> 34;
                        case 9 -> 40;
                        case 6 -> 41;
                        case 7 -> 35;
                        case 11 -> 11;
                        case 13 -> 9;
                        case 14 -> 10;
                        default -> 26;
                    };
                }
                default -> 0;
            };
            table[raw] = tile;
        }
        return table;
    }
}
