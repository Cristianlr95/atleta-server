package com.atleta.demo.service;

import com.atleta.demo.entity.Athlete;
import com.atleta.demo.entity.PlayerProfile;
import com.atleta.demo.repository.AthleteRepository;
import com.atleta.demo.repository.PlayerProfileRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.zip.CRC32;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ImageUploadContractTest {
    private static final int LIMIT = 3 * 1024 * 1024;
    private final TeamService teams = new TeamService(null, null, null, null, null, null, null, null, null, null);
    private final AthleteRepository athletes = mock(AthleteRepository.class);
    private final PlayerProfileRepository profiles = mock(PlayerProfileRepository.class);
    private final PlayerProfileService players = new PlayerProfileService(profiles, athletes, null, null, null);
    private Athlete athlete;

    @BeforeEach
    void preparePlayer() {
        reset(athletes, profiles);
        athlete = new Athlete("fixture@atleta.test", "fixture-hash", "Fixture");
        athlete.setAtletaUuid(UUID.randomUUID());
        when(athletes.findById(athlete.getAtletaUuid())).thenReturn(Optional.of(athlete));
        when(profiles.findById(athlete.getAtletaUuid())).thenReturn(Optional.of(new PlayerProfile(athlete, "Fixture")));
    }

    static byte[] fixture(String name) throws IOException {
        try (InputStream input = ImageUploadContractTest.class.getResourceAsStream("/images/upload/" + name + ".b64")) {
            assertNotNull(input, name);
            return Base64.getMimeDecoder().decode(input.readAllBytes());
        }
    }

    @Test
    void keepsValidFormatsAndMetadataForBothServiceEntryPoints() throws Exception {
        String[] fixtures = {"rgba.png", "baseline.jpg", "progressive.jpg", "lossy.webp", "lossless.webp", "extended.webp", "animated.webp"};
        for (String name : fixtures) {
            String extension = name.substring(name.lastIndexOf('.') + 1);
            String contentType = extension.equals("jpg") ? "image/jpeg" : "image/" + extension;
            byte[] image = fixture(name);
            assertStored(teams.storeTeamLogo(file(contentType, image)), "/uploads/team-logos/", extension, image);
            assertStored(players.updatePicture(athlete.getAtletaUuid(), file(contentType, image)).getPictureUrl(),
                    "/uploads/player-pictures/", extension, image);
        }
    }

    @Test
    void rejectsTruncatedImagesAndMismatchedMimeWithExistingMessages() throws Exception {
        rejectBoth("image/png", Arrays.copyOf(fixture("rgba.png"), 12));
        rejectBoth("image/jpeg", Arrays.copyOf(fixture("baseline.jpg"), 3));
        rejectBoth("image/webp", Arrays.copyOf(fixture("lossy.webp"), 12));
        rejectBoth("image/png", Arrays.copyOf(fixture("rgba.png"), fixture("rgba.png").length - 1));
        rejectBoth("image/jpeg", Arrays.copyOf(fixture("progressive.jpg"), fixture("progressive.jpg").length - 2));
        rejectBoth("image/webp", Arrays.copyOf(fixture("extended.webp"), fixture("extended.webp").length - 1));
        rejectBoth("image/png", fixture("baseline.jpg"));
        rejectBoth("image/jpeg", fixture("lossy.webp"));
        rejectBoth("image/webp", fixture("rgba.png"));
        assertNull(athlete.getPictureUrl());
        verify(athletes, never()).save(any());
    }

    @Test
    void rejectsInvalidContainerLengthsChecksumsAndMissingImagePayload() throws Exception {
        byte[] png = fixture("rgba.png");
        byte[] corruptCrc = png.clone();
        corruptCrc[29] ^= 1;
        rejectBoth("image/png", corruptCrc);
        byte[] noPixels = ByteBuffer.allocate(45).put(png, 0, 33).put(png, png.length - 12, 12).array();
        rejectBoth("image/png", noPixels);
        byte[] badChunkLength = png.clone();
        Arrays.fill(badChunkLength, 33, 37, (byte) 0xFF);
        rejectBoth("image/png", badChunkLength);

        rejectBoth("image/jpeg", new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xD9});
        byte[] jpeg = fixture("baseline.jpg");
        byte[] badSegmentLength = jpeg.clone();
        badSegmentLength[4] = (byte) 0xFF;
        badSegmentLength[5] = (byte) 0xFF;
        rejectBoth("image/jpeg", badSegmentLength);

        byte[] webp = fixture("lossy.webp");
        byte[] forgedSize = Arrays.copyOf(webp, 20);
        forgedSize[4] = 12;
        forgedSize[5] = forgedSize[6] = forgedSize[7] = 0;
        rejectBoth("image/webp", forgedSize);
        byte[] badFrame = webp.clone();
        badFrame[23] = 0; // corrupt VP8 start code (the payload starts at offset 20)
        rejectBoth("image/webp", badFrame);
        byte[] badLossless = fixture("lossless.webp");
        badLossless[20] = 0; // corrupt VP8L signature
        rejectBoth("image/webp", badLossless);
    }

    @Test
    void keepsThreeMiBBoundaryAndRejectsBothReportedAndActualOversize() throws Exception {
        byte[] exact = paddedPng(LIMIT);
        assertStored(teams.storeTeamLogo(file("image/png", exact)), "/uploads/team-logos/", "png", exact);
        assertStored(players.updatePicture(athlete.getAtletaUuid(), file("image/png", exact)).getPictureUrl(),
                "/uploads/player-pictures/", "png", exact);
        byte[] oversize = paddedPng(LIMIT + 1);
        assertRejected(() -> teams.storeTeamLogo(file("image/png", oversize)), "El logo excede el tamano maximo permitido (3 MB)");
        assertRejected(() -> players.updatePicture(athlete.getAtletaUuid(), file("image/png", oversize)).getPictureUrl(),
                "La imagen excede el tamano maximo permitido (3 MB)");
        MockMultipartFile misleading = new MockMultipartFile("file", "photo.png", "image/png", oversize) {
            @Override public long getSize() { return 100; }
        };
        assertRejected(() -> teams.storeTeamLogo(misleading), "El logo excede el tamano maximo permitido (3 MB)");
        assertRejected(() -> players.updatePicture(athlete.getAtletaUuid(), misleading).getPictureUrl(),
                "La imagen excede el tamano maximo permitido (3 MB)");
    }

    @Test
    void validatesAndPersistsTheSameBytesFromOneClosedStream() throws Exception {
        byte[] valid = fixture("rgba.png");
        MultipartFile teamFile = mock(MultipartFile.class);
        InputStream teamStream = spy(new ByteArrayInputStream(valid));
        InputStream invalid = new ByteArrayInputStream(new byte[] {1, 2, 3});
        when(teamFile.getSize()).thenReturn((long) valid.length);
        when(teamFile.getInputStream()).thenReturn(teamStream, invalid);
        when(teamFile.getContentType()).thenReturn("image/png");
        assertStored(teams.storeTeamLogo(teamFile), "/uploads/team-logos/", "png", valid);
        verify(teamFile, times(1)).getInputStream();
        verify(teamStream).close();

        MultipartFile playerFile = mock(MultipartFile.class);
        InputStream playerStream = spy(new ByteArrayInputStream(valid));
        when(playerFile.getSize()).thenReturn((long) valid.length);
        when(playerFile.getInputStream()).thenReturn(playerStream, invalid);
        when(playerFile.getContentType()).thenReturn("image/png");
        assertStored(players.updatePicture(athlete.getAtletaUuid(), playerFile).getPictureUrl(),
                "/uploads/player-pictures/", "png", valid);
        verify(playerFile, times(1)).getInputStream();
        verify(playerStream).close();
    }

    @Test
    void preservesEmptyUnsupportedAndReadFailureMessages() throws Exception {
        assertRejected(() -> teams.storeTeamLogo(null), "Debes seleccionar una imagen");
        assertRejected(() -> players.updatePicture(athlete.getAtletaUuid(), file("image/png", new byte[0])).getPictureUrl(),
                "Debes seleccionar una imagen");
        assertRejected(() -> teams.storeTeamLogo(file("image/gif", new byte[] {1})), "Formato de imagen no permitido");
        assertRejected(() -> players.updatePicture(athlete.getAtletaUuid(), file(null, new byte[] {1})).getPictureUrl(),
                "Formato de imagen no permitido");
        MultipartFile unreadable = mock(MultipartFile.class);
        when(unreadable.getContentType()).thenReturn("image/png");
        when(unreadable.getSize()).thenReturn(100L);
        when(unreadable.getInputStream()).thenThrow(new IOException("fixture"));
        assertRejected(() -> teams.storeTeamLogo(unreadable), "No se pudo leer el logo");
        assertRejected(() -> players.updatePicture(athlete.getAtletaUuid(), unreadable).getPictureUrl(), "No se pudo leer la imagen");
    }

    @Test
    void missingProfileDoesNotMutateAthleteOrSaveAnUnlinkedPicture() throws Exception {
        when(profiles.findById(athlete.getAtletaUuid())).thenReturn(Optional.empty());
        assertRejected(() -> players.updatePicture(athlete.getAtletaUuid(), file("image/png", fixture("rgba.png"))).getPictureUrl(),
                "No se encontro perfil de jugador con UUID: " + athlete.getAtletaUuid());
        // Clean only a file created by this test on an unfixed baseline.
        if (athlete.getPictureUrl() != null) Files.deleteIfExists(Path.of(athlete.getPictureUrl().substring(1)));
        assertNull(athlete.getPictureUrl());
        verify(athletes, never()).save(any());
    }

    private void rejectBoth(String mime, byte[] bytes) {
        assertRejected(() -> teams.storeTeamLogo(file(mime, bytes)), "El contenido del logo no coincide con una imagen valida");
        assertRejected(() -> players.updatePicture(athlete.getAtletaUuid(), file(mime, bytes)).getPictureUrl(),
                "El archivo no corresponde a una imagen valida");
    }

    private static MockMultipartFile file(String mime, byte[] bytes) {
        // Deliberately false filename: the extension must follow verified MIME/bytes.
        return new MockMultipartFile("file", "ignored.txt", mime, bytes);
    }

    private static void assertRejected(Callable<String> submit, String message) {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> {
            String unexpectedPath = submit.call();
            if (unexpectedPath != null) Files.deleteIfExists(Path.of(unexpectedPath.substring(1)));
        });
        assertEquals(message, failure.getMessage());
    }

    private static void assertStored(String url, String prefix, String extension, byte[] image) throws IOException {
        assertTrue(url.startsWith(prefix));
        assertTrue(url.endsWith("." + extension));
        Path path = Path.of(url.substring(1));
        try {
            assertArrayEquals(image, Files.readAllBytes(path));
        } finally {
            Files.deleteIfExists(path);
        }
    }

    private static byte[] paddedPng(int size) throws IOException {
        byte[] original = fixture("rgba.png");
        // Add an ancillary tEXt chunk before IEND to create a valid exact-size image.
        int length = size - original.length - 12;
        byte[] payload = new byte[length];
        payload[0] = 'a';
        Arrays.fill(payload, 2, length, (byte) 'x');
        byte[] type = {'t', 'E', 'X', 't'};
        CRC32 crc = new CRC32();
        crc.update(type);
        crc.update(payload);
        return ByteBuffer.allocate(size)
                .put(original, 0, original.length - 12)
                .putInt(length).put(type).put(payload).putInt((int) crc.getValue())
                .put(original, original.length - 12, 12).array();
    }
}
