package io.github.jaronie.centroidServer.service;

import io.github.jaronie.centroidServer.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SampleServiceTest {

    private static final String NAME = "clip.mp4";

    private static byte[] png(int width, int height, int rgb) throws Exception {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++)
            for (int x = 0; x < width; x++) img.setRGB(x, y, rgb);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private SampleService serviceReturning(byte[] bytes) {
        VideoLibraryService library = mock(VideoLibraryService.class);
        when(library.isKnownVideo(NAME)).thenReturn(true);
        ThumbnailService thumbnails = mock(ThumbnailService.class);
        when(thumbnails.thumbnailFor(NAME)).thenReturn(bytes);
        return new SampleService(library, thumbnails);
    }

    @Test
    void returnsUppercaseHexWithoutHash() throws Exception {
        assertEquals("FFA200", serviceReturning(png(10, 10, 0xFFA200)).colorAt(NAME, 3, 4));
    }

    @Test
    void padsLeadingZeros() throws Exception {
        assertEquals("00000A", serviceReturning(png(10, 10, 0x00000A)).colorAt(NAME, 0, 0));
    }

    @Test
    void lastPixelIsInBounds() throws Exception {
        assertEquals("112233", serviceReturning(png(10, 5, 0x112233)).colorAt(NAME, 9, 4));
    }

    @Test
    void outOfBoundsIsBadRequest() throws Exception {
        SampleService service = serviceReturning(png(10, 5, 0x112233));
        for (int[] p : new int[][] {{-1, 0}, {0, -1}, {10, 0}, {0, 5}}) {
            ApiException e = assertThrows(ApiException.class,
                    () -> service.colorAt(NAME, p[0], p[1]));
            assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        }
    }

    @Test
    void undecodableBytesAreServerError() {
        ApiException e = assertThrows(ApiException.class,
                () -> serviceReturning(new byte[] {1, 2, 3}).colorAt(NAME, 0, 0));
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, e.getStatus());
    }

    @Test
    void thumbnailFailurePropagates() {
        VideoLibraryService library = mock(VideoLibraryService.class);
        when(library.isKnownVideo("nope.mp4")).thenReturn(true);
        ThumbnailService thumbnails = mock(ThumbnailService.class);
        when(thumbnails.thumbnailFor("nope.mp4"))
                .thenThrow(ApiException.serverError("Error generating thumbnail"));
        ApiException e = assertThrows(ApiException.class,
                () -> new SampleService(library, thumbnails).colorAt("nope.mp4", 0, 0));
        assertEquals("Error generating thumbnail", e.getMessage());
    }

    @Test
    void unknownFilenameIsBadRequestAndNeverTouchesFfmpeg() {
        VideoLibraryService library = mock(VideoLibraryService.class);
        when(library.isKnownVideo("ghost.mp4")).thenReturn(false);
        ThumbnailService thumbnails = mock(ThumbnailService.class);

        ApiException e = assertThrows(ApiException.class,
                () -> new SampleService(library, thumbnails).colorAt("ghost.mp4", 0, 0));

        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        verifyNoInteractions(thumbnails);
    }
}