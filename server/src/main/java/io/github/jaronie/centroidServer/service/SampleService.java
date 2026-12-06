package io.github.jaronie.centroidServer.service;

import io.github.jaronie.centroidServer.exception.ApiException;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;

@Service
public class SampleService {

    private static final String THUMBNAIL_ERROR = "Error generating thumbnail";

    private final VideoLibraryService library;
    private final ThumbnailService thumbnails;

    public SampleService(VideoLibraryService library, ThumbnailService thumbnails) {
        this.library = library;
        this.thumbnails = thumbnails;
    }

    /** Returns the color at (x, y) of the video's first frame as RRGGBB, no '#'. */
    public String colorAt(String filename, int x, int y) {
        // A name that isn't in the library is the caller's mistake, not ours.
        if (!library.isKnownVideo(filename)) {
            throw ApiException.badRequest("Unknown video: " + filename);
        }

        // ffmpeg failures and the like still throw the 500 here.
        byte[] imageBytes = thumbnails.thumbnailFor(filename);

        BufferedImage image;
        try {
            image = ImageIO.read(new ByteArrayInputStream(imageBytes));
        } catch (IOException e) {
            throw ApiException.serverError(THUMBNAIL_ERROR, e);
        }
        if (image == null) {
            throw ApiException.serverError(THUMBNAIL_ERROR);
        }
        if (x < 0 || y < 0 || x >= image.getWidth() || y >= image.getHeight()) {
            throw ApiException.badRequest("x and y must be inside the frame ("
                    + image.getWidth() + "x" + image.getHeight() + ")");
        }

        return String.format("%06X", image.getRGB(x, y) & 0xFFFFFF);
    }
}