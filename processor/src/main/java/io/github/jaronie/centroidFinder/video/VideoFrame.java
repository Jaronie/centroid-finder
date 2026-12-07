package io.github.jaronie.centroidFinder.video;

 
import java.awt.image.BufferedImage;


public record VideoFrame(int index, double seconds, BufferedImage image) {
    
}
