package com.mayezer.streaminghistory.media;

import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.*;
import javax.imageio.ImageIO;

record PosterImage(byte[] bytes, int width, int height) {
    static PosterImage decode(byte[] input) throws IOException {
        if (input.length == 0 || input.length > LocalPosterStorage.MAX_BYTES) throw new IOException("Image too large");
        try (var stream = ImageIO.createImageInputStream(new ByteArrayInputStream(input))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new IOException("Unsupported image");
            var reader = readers.next();
            try {
                String format = reader.getFormatName();
                if (!format.equalsIgnoreCase("jpeg") && !format.equalsIgnoreCase("png")) throw new IOException("Unsupported image");
                reader.setInput(stream, true, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                if (w < 1 || h < 1 || (long) w * h > 16_000_000) throw new IOException("Invalid dimensions");
                double scale = Math.min(1, Math.min(640.0 / w, 960.0 / h));
                int width = Math.max(1, (int) (w * scale)), height = Math.max(1, (int) (h * scale));
                var resized = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                var graphics = resized.createGraphics();
                try {
                    graphics.setColor(Color.WHITE); graphics.fillRect(0, 0, width, height);
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    graphics.drawImage(reader.read(0), 0, 0, width, height, null);
                } finally { graphics.dispose(); }
                var output = new ByteArrayOutputStream();
                if (!ImageIO.write(resized, "jpeg", output)) throw new IOException("JPEG encoder unavailable");
                return new PosterImage(output.toByteArray(), width, height);
            } finally { reader.dispose(); }
        }
    }
}
