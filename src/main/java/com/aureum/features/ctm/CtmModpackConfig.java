package com.aureum.features.ctm;

import com.aureum.AureumMod;
import net.minecraftforge.common.config.Configuration;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class CtmModpackConfig {
    public static final String CAT_PROCEDURAL = "procedural";
    public static final int DEFAULT_MAX_PROCEDURAL_RULES = 64;
    public static final int MAX_ALLOWED_PROCEDURAL_RULES = 256;

    public record ProceduralEntry(
            String blockId,
            int metadata,
            CtmProceduralSprite.Mode mode,
            String baseTexture
    ) {
    }

    private static CtmModpackConfig instance = new CtmModpackConfig(DEFAULT_MAX_PROCEDURAL_RULES, Collections.emptyList());

    private final int maxProceduralRules;
    private final List<ProceduralEntry> entries;

    public CtmModpackConfig(int maxProceduralRules, List<ProceduralEntry> entries) {
        this.maxProceduralRules = Math.max(0, Math.min(MAX_ALLOWED_PROCEDURAL_RULES, maxProceduralRules));
        this.entries = entries != null ? Collections.unmodifiableList(entries) : Collections.emptyList();
    }

    public static CtmModpackConfig getInstance() {
        return instance;
    }

    public static CtmModpackConfig loadOrCreate(Path path) {
        Configuration forge = new Configuration(path.toFile());
        forge.load();
        int maxRules = forge.getInt(
                "maxProceduralRules",
                CAT_PROCEDURAL,
                DEFAULT_MAX_PROCEDURAL_RULES,
                0,
                MAX_ALLOWED_PROCEDURAL_RULES,
                "Safety cap on custom procedural CTM rules to protect Block Atlas VRAM."
        );
        String[] rawEntries = forge.getStringList(
                "proceduralRules",
                CAT_PROCEDURAL,
                new String[0],
                "Format: blockId|meta(* or 0-15)|mode(GLASS_47, BOOKSHELF_HORIZONTAL, TOP_SEAMLESS)|baseTexture(ns:textures/blocks/file.png)"
        );
        if (forge.hasChanged()) {
            forge.save();
        }
        List<ProceduralEntry> parsed = parseEntries(rawEntries);
        instance = new CtmModpackConfig(maxRules, parsed);
        return instance;
    }

    public static List<ProceduralEntry> parseEntries(String[] rawEntries) {
        if (rawEntries == null || rawEntries.length == 0) {
            return Collections.emptyList();
        }
        List<ProceduralEntry> out = new ArrayList<>(rawEntries.length);
        for (String line : rawEntries) {
            ProceduralEntry entry = parseLine(line);
            if (entry != null) {
                out.add(entry);
            }
        }
        return out;
    }

    public static ProceduralEntry parseLine(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("#")) {
            return null;
        }
        String[] parts = trimmed.split("\\|");
        if (parts.length < 4) {
            AureumMod.LOGGER.warn("Ignoring malformed aureum_ctm.cfg entry (expected 4 fields): {}", trimmed);
            return null;
        }
        String blockId = parts[0].trim();
        String metaRaw = parts[1].trim();
        String modeRaw = parts[2].trim().toUpperCase(Locale.ROOT);
        String texture = parts[3].trim();
        if (blockId.isEmpty() || texture.isEmpty()) {
            return null;
        }
        int meta = -1;
        if (!metaRaw.equals("*") && !metaRaw.isEmpty()) {
            try {
                meta = Integer.parseInt(metaRaw);
                if (meta < 0 || meta > 15) {
                    return null;
                }
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        CtmProceduralSprite.Mode mode;
        try {
            mode = CtmProceduralSprite.Mode.valueOf(modeRaw);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        return new ProceduralEntry(blockId, meta, mode, texture);
    }

    public int getMaxProceduralRules() {
        return maxProceduralRules;
    }

    public List<ProceduralEntry> getEntries() {
        return entries;
    }
}
