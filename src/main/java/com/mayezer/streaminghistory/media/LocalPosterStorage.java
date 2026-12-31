package com.mayezer.streaminghistory.media;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class LocalPosterStorage implements PosterStorage {
    static final int MAX_BYTES = 8 * 1024 * 1024;
    private final Path root;

    public LocalPosterStorage(@Value("${media.posters.directory:data/posters}") String directory) {
        root = Path.of(directory).toAbsolutePath().normalize();
    }

    static String checksum(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private Path path(String key) throws IOException {
        if (key == null || !key.matches("[0-9a-f]{64}")) throw new IOException("Invalid asset key");
        if (Files.isSymbolicLink(root)) throw new IOException("Storage directory is a symbolic link");
        return root.resolve(key + ".jpg");
    }

    @Override public synchronized void put(String key, byte[] bytes) throws IOException {
        Path target = path(key);
        if (bytes.length == 0 || bytes.length > MAX_BYTES || !key.equals(checksum(bytes)))
            throw new IOException("Invalid asset bytes");
        Files.createDirectories(root);
        if (Files.getFileStore(root).supportsFileAttributeView("posix"))
            Files.setPosixFilePermissions(root, PosixFilePermissions.fromString("rwx------"));
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            try { if (java.util.Arrays.equals(read(key), bytes)) return; }
            catch (IOException damaged) { /* Verified replacement below repairs the same object. */ }
            // Repair a damaged object only with verified bytes for the same content key.
            if (Files.isSymbolicLink(target)) throw new IOException("Invalid asset object");
        }
        Path temporary = Files.createTempFile(root, ".poster-", ".tmp");
        try {
            Files.write(temporary, bytes);
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temporary); }
    }

    @Override public byte[] read(String key) throws IOException {
        Path file = path(key);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_BYTES)
            throw new IOException("Missing or oversized asset");
        byte[] bytes;
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) { bytes = input.readNBytes(MAX_BYTES + 1); }
        if (bytes.length == 0 || bytes.length > MAX_BYTES || !key.equals(checksum(bytes)))
            throw new IOException("Damaged asset");
        return bytes;
    }

    @Override public void delete(String key) throws IOException { Files.deleteIfExists(path(key)); }
}
