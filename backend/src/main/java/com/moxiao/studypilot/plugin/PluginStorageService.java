package com.moxiao.studypilot.plugin;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.regex.Pattern;

@Service
public class PluginStorageService {
    static final int MAX_BUNDLE_BYTES = 1024 * 1024;
    static final int MAX_FRONTEND_BYTES = 256 * 1024;
    private static final Pattern ID = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9_-]{0,35}");
    private final Path root;
    private final Path examples;

    public PluginStorageService(
            @Value("${studypilot.plugins.storage-root:data/plugins}") String storageRoot,
            @Value("${studypilot.plugins.examples-dir:plugin-runtime/examples}") String examplesDir
    ) {
        Path cwd = Path.of("").toAbsolutePath();
        Path backend = Files.isRegularFile(cwd.resolve("backend/pom.xml")) ? cwd.resolve("backend") : cwd;
        root = backend.resolve(storageRoot).normalize();
        examples = resolveProjectDirectory(cwd, examplesDir);
    }

    static Path resolveProjectDirectory(Path cwd, String configured) {
        Path path = Path.of(configured);
        Path local = cwd.resolve(path).normalize();
        if (path.isAbsolute() || Files.isDirectory(local) || !cwd.endsWith("backend")) {
            return local;
        }
        return cwd.getParent().resolve(path).normalize();
    }

    Path createBundle(String ownerId, String pluginId) throws IOException {
        Path bundle = bundle(ownerId, pluginId);
        Files.createDirectories(root);
        requireDirectory(root);
        Path owner = bundle.getParent();
        try {
            Files.createDirectory(owner);
        } catch (FileAlreadyExistsException existing) {
            requireDirectory(owner);
        }
        return Files.createDirectory(bundle);
    }

    Path existingBundle(String ownerId, String pluginId) throws IOException {
        Path bundle = bundle(ownerId, pluginId);
        requireDirectory(root);
        requireDirectory(bundle.getParent());
        requireDirectory(bundle);
        return bundle;
    }

    void deleteBundle(String ownerId, String pluginId) throws IOException {
        Path bundle = bundle(ownerId, pluginId);
        if (ownerDirectoryExists(bundle)) {
            deleteTree(bundle);
        }
    }

    Path stageUninstall(String ownerId, String pluginId) throws IOException {
        Path bundle = bundle(ownerId, pluginId);
        if (!ownerDirectoryExists(bundle)) {
            return null;
        }
        Path pending = pendingUninstall(bundle);
        if (Files.notExists(bundle, LinkOption.NOFOLLOW_LINKS)) {
            return Files.exists(pending, LinkOption.NOFOLLOW_LINKS) ? pending : null;
        }
        if (Files.exists(pending, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("插件卸载目录已存在");
        }
        return Files.move(bundle, pending, StandardCopyOption.ATOMIC_MOVE);
    }

    void restoreUninstall(String ownerId, String pluginId, Path pending) throws IOException {
        Files.move(pending, bundle(ownerId, pluginId), StandardCopyOption.ATOMIC_MOVE);
    }

    boolean finishUninstall(String ownerId, String pluginId) throws IOException {
        Path bundle = bundle(ownerId, pluginId);
        if (!ownerDirectoryExists(bundle)) {
            return false;
        }
        Path pending = pendingUninstall(bundle);
        if (Files.notExists(pending, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        deleteTree(pending);
        return true;
    }

    private static Path pendingUninstall(Path bundle) {
        return bundle.resolveSibling(".uninstall-" + bundle.getFileName());
    }

    private boolean ownerDirectoryExists(Path bundle) throws IOException {
        if (Files.notExists(root, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        requireDirectory(root);
        if (Files.notExists(bundle.getParent(), LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        requireDirectory(bundle.getParent());
        return true;
    }

    Scratch scratch() throws IOException {
        Files.createDirectories(root);
        requireDirectory(root);
        return new Scratch(Files.createTempDirectory(root, ".verify-"));
    }

    Scratch stageUpdate(Path live) throws IOException {
        return new Scratch(Files.createTempDirectory(live.getParent(), ".candidate-"));
    }

    UpdateSwap publishUpdate(Path live, Path candidate) throws IOException {
        Path data = live.resolve("storage");
        if (Files.exists(data, LinkOption.NOFOLLOW_LINKS)) {
            copyStorage(data, candidate.resolve("storage"));
        }
        Path backup = Files.createTempDirectory(live.getParent(), ".snapshot-");
        var swap = new UpdateSwap(live, backup);
        try {
            Files.move(live, swap.oldBundle(), StandardCopyOption.ATOMIC_MOVE);
            Files.move(candidate, live, StandardCopyOption.ATOMIC_MOVE);
            return swap;
        } catch (IOException failure) {
            try {
                if (Files.exists(swap.oldBundle(), LinkOption.NOFOLLOW_LINKS)) {
                    swap.restore();
                } else {
                    swap.discard();
                }
            } catch (IOException restoreFailure) {
                failure.addSuppressed(restoreFailure);
            }
            throw failure;
        }
    }

    private static void copyStorage(Path from, Path to) throws IOException {
        requireDirectory(from);
        Files.walkFileTree(from, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Files.createDirectory(to.resolve(from.relativize(dir)));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (!attrs.isRegularFile()) {
                    throw new IOException("插件存储包含非普通文件");
                }
                Files.copy(file, to.resolve(from.relativize(file)), LinkOption.NOFOLLOW_LINKS);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    record Scratch(Path path) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            deleteTree(path);
        }
    }

    record UpdateSwap(Path live, Path backup) {
        private Path oldBundle() {
            return backup.resolve("bundle");
        }

        void rollback() throws IOException {
            Files.move(live, backup.resolve("rejected"), StandardCopyOption.ATOMIC_MOVE);
            restore();
        }

        private void restore() throws IOException {
            Files.move(oldBundle(), live, StandardCopyOption.ATOMIC_MOVE);
            discard();
        }

        void discard() throws IOException {
            deleteTree(backup);
        }
    }

    Path exampleBundle(String code) throws IOException {
        Path dir = examples.resolve(safeId(code));
        requireDirectory(examples);
        requireDirectory(dir);
        return dir;
    }

    void writeBundle(Path bundle, PluginManifest manifest, PluginDtos.InstallRequest request) throws IOException {
        byte[] manifestBytes = bytes(manifest.json().toString());
        byte[] schema = bytes(request.schemaSql());
        byte[] backend = bytes(request.backendCode());
        byte[] frontend = bytes(request.frontendHtml());
        if ((long) manifestBytes.length + schema.length + backend.length + frontend.length > MAX_BUNDLE_BYTES) {
            throw new IllegalArgumentException("插件包超过 1 MiB 大小限制");
        }
        write(bundle, "manifest.json", manifestBytes);
        if (request.schemaSql() != null) {
            write(bundle, "schema.sql", schema);
        }
        if (request.backendCode() != null) {
            write(bundle, "backend/handler.py", backend);
        }
        if (request.frontendHtml() != null && manifest.frontendEntry() != null) {
            write(bundle, manifest.frontendEntry(), frontend);
        }
    }

    String readFile(Path bundle, String entry, int limit) throws IOException {
        Path file = checkedFile(bundle, entry);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("插件文件不存在或不是普通文件");
        }
        try (InputStream stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] content = stream.readNBytes(limit + 1);
            if (content.length > limit) {
                throw new IOException("插件文件超过大小限制");
            }
            return new String(content, StandardCharsets.UTF_8);
        }
    }

    String readOptionalFile(Path bundle, String entry) throws IOException {
        Path file = checkedPath(bundle, entry);
        requireDirectory(bundle);
        for (Path part : bundle.relativize(file.getParent())) {
            bundle = bundle.resolve(part);
            if (Files.notExists(bundle, LinkOption.NOFOLLOW_LINKS)) {
                return null;
            }
            requireDirectory(bundle);
        }
        return Files.notExists(file, LinkOption.NOFOLLOW_LINKS) ? null : readFile(bundle, file.getFileName().toString(),
                entry.endsWith(".html") ? MAX_FRONTEND_BYTES : MAX_BUNDLE_BYTES);
    }

    private Path bundle(String ownerId, String pluginId) {
        return root.resolve(safeId(ownerId)).resolve(safeId(pluginId));
    }

    private static String safeId(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            throw new IllegalArgumentException("无效的插件目录标识");
        }
        return id;
    }

    private static Path checkedFile(Path bundle, String entry) throws IOException {
        Path file = checkedPath(bundle, entry);
        requireDirectory(bundle);
        for (Path parent = file.getParent(); !parent.equals(bundle); parent = parent.getParent()) {
            requireDirectory(parent);
        }
        return file;
    }

    private static Path checkedPath(Path bundle, String entry) {
        Path file = bundle.resolve(entry).normalize();
        if (!file.startsWith(bundle) || file.equals(bundle)) {
            throw new IllegalArgumentException("插件文件路径超出目录范围");
        }
        return file;
    }

    private static void requireDirectory(Path path) throws IOException {
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("插件目录不存在或不是普通目录");
        }
    }

    private static void write(Path bundle, String entry, byte[] content) throws IOException {
        Path file = bundle.resolve(entry);
        Files.createDirectories(file.getParent());
        Files.write(file, content, StandardOpenOption.CREATE_NEW);
    }

    private static byte[] bytes(String value) {
        return value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);
    }

    private static void deleteTree(Path path) throws IOException {
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        Files.walkFileTree(path, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException failure) throws IOException {
                if (failure != null) {
                    throw failure;
                }
                Files.delete(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
