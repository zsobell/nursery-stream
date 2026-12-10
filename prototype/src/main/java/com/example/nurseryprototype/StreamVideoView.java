package com.example.nurseryprototype;

import android.content.Context;
import android.view.Gravity;
import android.view.SurfaceView;
import android.widget.FrameLayout;
import androidx.media3.common.VideoSize;

final class StreamVideoView extends FrameLayout {
    final SurfaceView surface;
    private float aspectRatio;

    StreamVideoView(Context context) {
        super(context);
        surface = new SurfaceView(context);
        addView(surface, new LayoutParams(1, 1, Gravity.CENTER));
    }

    void setVideoSize(VideoSize size) {
        aspectRatio = size.height > 0 ? (size.width * size.pixelWidthHeightRatio) / size.height : 0;
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int height = MeasureSpec.getSize(heightSpec);
        LayoutParams params = (LayoutParams) surface.getLayoutParams();
        params.width = fitWidth(width, height, aspectRatio);
        params.height = fitHeight(width, height, aspectRatio);
        super.onMeasure(widthSpec, heightSpec);
    }

    static int fitWidth(int width, int height, float aspectRatio) {
        return aspectRatio > 0 ? Math.max(1, Math.min(width, Math.round(height * aspectRatio))) : 1;
    }

    static int fitHeight(int width, int height, float aspectRatio) {
        return aspectRatio > 0 ? Math.max(1, Math.min(height, Math.round(width / aspectRatio))) : 1;
    }
}
