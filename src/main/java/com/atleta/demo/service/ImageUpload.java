package com.atleta.demo.service;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** One bounded read: the bytes checked are exactly the bytes persisted. */
record ImageUpload(String extension, byte[] bytes) {
    private static final int MAX_BYTES = 3 * 1024 * 1024;
    private static final String UNSUPPORTED = "Formato de imagen no permitido";

    enum Use {
        LOGO("El logo excede el tamano maximo permitido (3 MB)", "No se pudo leer el logo",
                "El contenido del logo no coincide con una imagen valida", "No se pudo guardar el logo"),
        PICTURE("La imagen excede el tamano maximo permitido (3 MB)", "No se pudo leer la imagen",
                "El archivo no corresponde a una imagen valida", "No se pudo guardar la imagen");

        final String tooLarge;
        final String unreadable;
        final String invalid;
        final String unsaved;

        Use(String tooLarge, String unreadable, String invalid, String unsaved) {
            this.tooLarge = tooLarge;
            this.unreadable = unreadable;
            this.invalid = invalid;
            this.unsaved = unsaved;
        }
    }

    static ImageUpload read(MultipartFile file, Use use) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Debes seleccionar una imagen");
        }
        requireWithinLimit(file.getSize(), use);
        String mime = file.getContentType();
        String extension = extensionFor(mime);
        byte[] data = readBounded(file, use);
        if (!ImageContainerValidation.valid(extension, data)) {
            throw new IllegalArgumentException(use.invalid);
        }
        return new ImageUpload(extension, data);
    }

    private static String extensionFor(String mime) {
        if (mime == null) {
            throw new IllegalArgumentException(UNSUPPORTED);
        }
        return switch (mime) {
            case "image/png" -> "png";
            case "image/jpeg" -> "jpg";
            case "image/webp" -> "webp";
            default -> throw new IllegalArgumentException(UNSUPPORTED);
        };
    }

    private static void requireWithinLimit(long size, Use use) {
        if (size > MAX_BYTES) {
            throw new IllegalArgumentException(use.tooLarge);
        }
    }

    private static byte[] readBounded(MultipartFile file, Use use) {
        try (InputStream input = file.getInputStream()) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            requireWithinLimit(bytes.length, use);
            return bytes;
        } catch (IOException failure) {
            throw new IllegalArgumentException(use.unreadable, failure);
        }
    }

    void store(Path directory, String fileName, Use use) {
        try {
            Files.createDirectories(directory);
            Path temporary = Files.createTempFile(directory, ".upload-", ".tmp");
            try {
                Files.write(temporary, bytes);
                Files.move(temporary, directory.resolve(fileName));
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException failure) {
            throw new IllegalArgumentException(use.unsaved, failure);
        }
    }
}
