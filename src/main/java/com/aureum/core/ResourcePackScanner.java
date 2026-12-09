package com.aureum.core;

import com.aureum.AureumMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.AbstractResourcePack;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.ResourcePackRepository;
import net.minecraft.util.ResourceLocation;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class ResourcePackScanner {
    private static final Field PACK_FILE_FIELD = findPackFileField();
    private static final Field DEFAULT_PACKS_FIELD = findDefaultPacksField();
    private static final Map<Class<?>, Optional<Field>> WRAPPER_PACK_FIELDS = new ConcurrentHashMap<>();
    private static final Map<String, CachedPackIndex> PACK_CACHE = new ConcurrentHashMap<>();

    private record CachedPackIndex(long lastModified, long size, List<String> paths) {
    }

    private ResourcePackScanner() {
    }

    public static void invalidateCache() {
        PACK_CACHE.clear();
    }

    private static Field findPackFileField() {
        for (Field f : AbstractResourcePack.class.getDeclaredFields()) {
            if (f.getType() == File.class) {
                f.setAccessible(true);
                return f;
            }
        }
        return null;
    }

    private static Field findDefaultPacksField() {
        for (Field f : Minecraft.class.getDeclaredFields()) {
            if (List.class.isAssignableFrom(f.getType())) {
                String name = f.getName();
                if (name.equals("defaultResourcePacks") || name.equals("field_110449_ao")) {
                    f.setAccessible(true);
                    return f;
                }
            }
        }
        return null;
    }

    private static IResourcePack unwrapPack(IResourcePack pack) {
        IResourcePack current = pack;
        for (int depth = 0; depth < 4 && current != null; depth++) {
            if (current instanceof AbstractResourcePack) {
                return current;
            }
            Optional<Field> innerOpt = WRAPPER_PACK_FIELDS.computeIfAbsent(current.getClass(), cls -> {
                for (Field f : cls.getDeclaredFields()) {
                    if (IResourcePack.class.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        return Optional.of(f);
                    }
                }
                return Optional.empty();
            });
            if (innerOpt.isEmpty()) {
                return current;
            }
            Field inner = innerOpt.get();
            try {
                Object next = inner.get(current);
                if (next instanceof IResourcePack nextPack && nextPack != current) {
                    current = nextPack;
                } else {
                    return current;
                }
            } catch (IllegalAccessException e) {
                return current;
            }
        }
        return current;
    }

    public static List<ResourceLocation> findResources(String domain, String pathPrefix, String suffix) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.getResourcePackRepository() == null) {
            return Collections.emptyList();
        }
        String normalizedPrefix = "assets/" + domain + "/" + trimLeadingSlash(pathPrefix);
        String lowerSuffix = suffix != null ? suffix.toLowerCase(Locale.ROOT) : "";
        Set<String> foundPaths = new LinkedHashSet<>();

        List<IResourcePack> orderedPacks = collectActivePacks(mc);
        for (int i = 0, n = orderedPacks.size(); i < n; i++) {
            scanPack(orderedPacks.get(i), normalizedPrefix, lowerSuffix, foundPaths);
        }

        if (foundPaths.isEmpty()) {
            return Collections.emptyList();
        }
        List<ResourceLocation> result = new ArrayList<>(foundPaths.size());
        int domainStripLen = ("assets/" + domain + "/").length();
        for (String fullPath : foundPaths) {
            if (fullPath.length() > domainStripLen) {
                result.add(new ResourceLocation(domain, fullPath.substring(domainStripLen)));
            }
        }
        result.sort((a, b) -> a.getPath().compareTo(b.getPath()));
        return result;
    }

    @SuppressWarnings("unchecked")
    private static List<IResourcePack> collectActivePacks(Minecraft mc) {
        List<IResourcePack> packs = new ArrayList<>();
        if (DEFAULT_PACKS_FIELD != null) {
            try {
                Object val = DEFAULT_PACKS_FIELD.get(mc);
                if (val instanceof List<?> list) {
                    for (Object item : list) {
                        if (item instanceof IResourcePack p) {
                            packs.add(p);
                        }
                    }
                }
            } catch (IllegalAccessException ignored) {
            }
        }
        ResourcePackRepository repo = mc.getResourcePackRepository();
        if (repo != null) {
            IResourcePack serverPack = repo.getServerResourcePack();
            if (serverPack != null) {
                packs.add(serverPack);
            }
            List<ResourcePackRepository.Entry> entries = repo.getRepositoryEntries();
            for (int i = 0, n = entries.size(); i < n; i++) {
                IResourcePack pack = entries.get(i).getResourcePack();
                if (pack != null) {
                    packs.add(pack);
                }
            }
        }
        return packs;
    }

    private static void scanPack(IResourcePack rawPack, String prefix, String lowerSuffix, Set<String> out) {
        IResourcePack unwrapped = unwrapPack(rawPack);
        if (!(unwrapped instanceof AbstractResourcePack abstractPack) || PACK_FILE_FIELD == null) {
            return;
        }
        File root;
        try {
            root = (File) PACK_FILE_FIELD.get(abstractPack);
        } catch (IllegalAccessException e) {
            return;
        }
        if (root == null || !root.exists()) {
            return;
        }
        List<String> indexed = getOrIndexPack(root);
        for (int i = 0, n = indexed.size(); i < n; i++) {
            String path = indexed.get(i);
            if (path.startsWith(prefix) && path.toLowerCase(Locale.ROOT).endsWith(lowerSuffix)) {
                out.add(path);
            }
        }
    }

    private static List<String> getOrIndexPack(File root) {
        String key = root.getAbsolutePath();
        if (root.isFile()) {
            long mtime = root.lastModified();
            long size = root.length();
            CachedPackIndex cached = PACK_CACHE.get(key);
            if (cached != null && cached.lastModified == mtime && cached.size == size) {
                return cached.paths;
            }
            List<String> paths = indexZip(root);
            PACK_CACHE.put(key, new CachedPackIndex(mtime, size, paths));
            return paths;
        }
        if (root.isDirectory()) {
            CachedPackIndex cached = PACK_CACHE.get(key);
            if (cached != null) {
                return cached.paths;
            }
            List<String> paths = indexDirectory(root.toPath());
            PACK_CACHE.put(key, new CachedPackIndex(0L, 0L, paths));
            return paths;
        }
        return Collections.emptyList();
    }

    private static List<String> indexDirectory(Path rootDir) {
        Path assetsDir = rootDir.resolve("assets");
        if (!Files.isDirectory(assetsDir)) {
            return Collections.emptyList();
        }
        List<String> out = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(assetsDir)) {
            walk.filter(Files::isRegularFile).forEach(p ->
                    out.add(rootDir.relativize(p).toString().replace('\\', '/')));
        } catch (IOException e) {
            AureumMod.LOGGER.warn("Failed scanning resource pack directory {}", assetsDir, e);
        }
        return out;
    }

    private static List<String> indexZip(File zipFile) {
        List<String> out = new ArrayList<>();
        try (ZipFile zip = new ZipFile(zipFile)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName().replace('\\', '/');
                while (name.startsWith("./")) {
                    name = name.substring(2);
                }
                while (name.startsWith("/")) {
                    name = name.substring(1);
                }
                if (name.startsWith("assets/")) {
                    out.add(name);
                }
            }
        } catch (IOException e) {
            AureumMod.LOGGER.warn("Failed scanning resource pack zip {}", zipFile.getName(), e);
        }
        return out;
    }

    private static String trimLeadingSlash(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        return s.startsWith("/") ? s.substring(1) : s;
    }
}
