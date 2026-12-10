package com.example.nurseryprototype;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class StreamVideoViewTest {
    @Test public void repeatedRotationsFitWithoutStretching() {
        float cameraAspect = 2688f / 1520;
        assertFit(1080, 2400, cameraAspect, 1080, 611);
        assertFit(2400, 1080, cameraAspect, 1910, 1080);
        assertFit(1080, 2400, cameraAspect, 1080, 611);
    }

    @Test public void unknownVideoSizeKeepsSurfaceMinimal() {
        assertFit(1080, 2400, 0, 1, 1);
    }

    private static void assertFit(int width, int height, float aspect, int fitWidth, int fitHeight) {
        assertEquals(fitWidth, StreamVideoView.fitWidth(width, height, aspect));
        assertEquals(fitHeight, StreamVideoView.fitHeight(width, height, aspect));
    }
}
