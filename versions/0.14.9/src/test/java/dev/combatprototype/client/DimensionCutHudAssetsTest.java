package dev.combatprototype.client;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class DimensionCutHudAssetsTest {
    private static final String ROOT = "/assets/combatprototype/textures/gui/dimension_cut/";
    private static final Map<String, String> SHA256 = Map.of(
            "empty.png", "6EF5C1B1022F890C606EC85F71380A9EC716E6DECBA5EFC18CB92B4370D2B42E",
            "progress.png", "798915D79CC12D31E0C5A7439A687CFFE1894C1C99A72CDC1126539E6A9433F6",
            "full.png", "9077892D84097B29B1019761D311215E8AF98BD033DBE9285BC87934A746455D",
            "perfect-window.png", "356CCD350F9E58817A56A20D880A0E3A109477D56D9523C8712CF12A7449B08C");

    private byte[] resourceBytes(String file) throws IOException {
        try (var input = getClass().getResourceAsStream(ROOT + file)) {
            assertNotNull(input, ROOT + file);
            return input.readAllBytes();
        }
    }

    @Test void packagedPngsMatchEveryAuthoritativeByteAndRetainRgbaDimensions() throws IOException, NoSuchAlgorithmException {
        for (var expected : SHA256.entrySet()) {
            byte[] bytes = resourceBytes(expected.getKey());
            assertEquals(expected.getValue(), HexFormat.of().withUpperCase().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(bytes)), expected.getKey());
            var image = ImageIO.read(new ByteArrayInputStream(bytes));
            assertNotNull(image, expected.getKey());
            assertEquals(512, image.getWidth());
            assertEquals(96, image.getHeight());
            assertTrue(image.getColorModel().hasAlpha());
        }
    }

    @Test void progressCropContainsOnlyTheOriginalSixtyPercentFillAndLeavesTheFrameFixed() throws IOException {
        var empty = ImageIO.read(new ByteArrayInputStream(resourceBytes("empty.png")));
        var progress = ImageIO.read(new ByteArrayInputStream(resourceBytes("progress.png")));
        int changed = 0;
        for (int y = 0; y < empty.getHeight(); y++) {
            for (int x = 0; x < empty.getWidth(); x++) {
                if (empty.getRGB(x, y) == progress.getRGB(x, y)) continue;
                changed++;
                assertTrue(x >= DimensionCutHud.FILL_X && x < DimensionCutHud.FILL_X + DimensionCutHud.PROGRESS_SAMPLE_WIDTH
                        && y >= DimensionCutHud.FILL_Y && y < DimensionCutHud.FILL_Y + DimensionCutHud.FILL_HEIGHT,
                        "Unexpected progress change outside the fill: " + x + "," + y);
            }
        }
        assertTrue(changed > 3_000, "The crop must contain the genuine blue fill");
        assertEquals(0.6, (double) DimensionCutHud.PROGRESS_SAMPLE_WIDTH / DimensionCutHud.FILL_WIDTH, 1e-12);
    }
}
