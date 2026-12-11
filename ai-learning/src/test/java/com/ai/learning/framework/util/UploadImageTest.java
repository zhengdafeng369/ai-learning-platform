package com.ai.learning.framework.util;

import com.ai.learning.framework.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UploadImageTest {
    @Test
    void checksContentAndDimensionsBeforeStorage() throws IOException {
        byte[] valid = png(800);
        assertDoesNotThrow(() -> UploadImage.validatePaper(page("valid.png", valid)));
        assertThrows(BusinessException.class, () -> UploadImage.validatePaper(page("wrong.jpg", valid)));
        assertThrows(BusinessException.class, () -> UploadImage.validatePaper(page("broken.png", new byte[]{1, 2})));
        byte[] tooSmall = png(100);
        assertThrows(BusinessException.class, () -> UploadImage.validatePaper(page("small.png", tooSmall)));
    }

    private byte[] png(int side) throws IOException {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB), "png", output);
        return output.toByteArray();
    }

    private MockMultipartFile page(String filename, byte[] content) {
        return new MockMultipartFile("paperFiles", filename, null, content);
    }
}
