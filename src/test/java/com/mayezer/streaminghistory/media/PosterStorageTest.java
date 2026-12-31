package com.mayezer.streaminghistory.media;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.*;

class PosterStorageTest {
    @TempDir Path directory;
    static byte[] png(int width, int height) throws IOException {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", output);
        return output.toByteArray();
    }
    @Test void decodesActualBytesAndBoundsBothDimensions() throws Exception {
        var image = PosterImage.decode(png(1400, 2400));
        assertThat(image.width()).isEqualTo(560); assertThat(image.height()).isEqualTo(960);
        assertThat(ImageIO.read(new ByteArrayInputStream(image.bytes())).getWidth()).isEqualTo(560);
    }
    @Test void rejectsActiveAndInvalidImagesAndOversizedPayloads() {
        for (byte[] bytes : new byte[][]{new byte[0], "<svg onload='alert(1)'/>".getBytes(), new byte[8_388_609]})
            assertThatThrownBy(() -> PosterImage.decode(bytes)).isInstanceOf(IOException.class);
    }
    @Test void contentDeduplicatesAndSurvivesNewStorageInstances() throws Exception {
        byte[] bytes = PosterImage.decode(png(30, 40)).bytes(); String key = LocalPosterStorage.checksum(bytes);
        var storage = new LocalPosterStorage(directory.toString()); storage.put(key, bytes); storage.put(key, bytes);
        try (var files = Files.list(directory)) { assertThat(files.count()).isOne(); }
        assertThat(new LocalPosterStorage(directory.toString()).read(key)).containsExactly(bytes);
        storage.delete(key); assertThatThrownBy(() -> storage.read(key)).isInstanceOf(IOException.class);
    }
    @Test void rejectsTraversalTamperingAndSymlinkObjects() throws Exception {
        var storage = new LocalPosterStorage(directory.toString());
        byte[] bytes = png(10, 10); String key = LocalPosterStorage.checksum(bytes);
        assertThatThrownBy(() -> storage.put("../outside", bytes)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> storage.put("a".repeat(64), bytes)).isInstanceOf(IOException.class);
        storage.put(key, bytes); Files.write(directory.resolve(key + ".jpg"), new byte[]{1});
        assertThatThrownBy(() -> storage.read(key)).isInstanceOf(IOException.class);
        Files.delete(directory.resolve(key + ".jpg"));
        Files.createSymbolicLink(directory.resolve(key + ".jpg"), directory.resolve("outside"));
        assertThatThrownBy(() -> storage.put(key, bytes)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> storage.read(key)).isInstanceOf(IOException.class);
    }
    @Test void refusesSymlinkStorageAndUnavailableDirectories() throws Exception {
        Path link = directory.resolve("link"); Files.createSymbolicLink(link, directory);
        assertThatThrownBy(() -> new LocalPosterStorage(link.toString()).read("a".repeat(64))).isInstanceOf(IOException.class);
        Path file = directory.resolve("file"); Files.write(file, new byte[]{1});
        byte[] bytes = png(1, 1);
        assertThatThrownBy(() -> new LocalPosterStorage(file.toString()).put(LocalPosterStorage.checksum(bytes), bytes)).isInstanceOf(IOException.class);
    }
}
