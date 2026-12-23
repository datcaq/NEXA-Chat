package com.nexa.chat.feature.messaging.realtime;

import android.view.*;
import android.widget.ImageView;

final class ZoomPhoto extends androidx.appcompat.widget.AppCompatImageView {
    private final ScaleGestureDetector pinch;
    private final GestureDetector taps;
    private float zoom = 1f;
    ZoomPhoto(android.content.Context context) {
        super(context);
        setScaleType(ImageView.ScaleType.FIT_CENTER);
        setBackgroundColor(android.graphics.Color.BLACK);
        setContentDescription(context.getText(com.nexa.chat.R.string.chat_image));
        pinch=new ScaleGestureDetector(context,new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                scale(zoom*detector.getScaleFactor());
                return true;
            }
        });
        taps=new GestureDetector(context,new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onDoubleTap(MotionEvent e) {
                scale(zoom>1f ? 1f : 2.5f);
                return true;
            }
            @Override public boolean onScroll(MotionEvent a,MotionEvent b,float dx,float dy) {
                if (!pinch.isInProgress()) pan(getScrollX()+dx,getScrollY()+dy);
                return true;
            }
        });
    }
    private void scale(float value) {
        zoom=Math.min(5f,Math.max(1f,value));
        pan(getScrollX(),getScrollY());
        invalidate();
    }
    private void pan(float x,float y) {
        float maxX=getWidth()*(zoom-1)/2, maxY=getHeight()*(zoom-1)/2;
        scrollTo(Math.round(Math.max(-maxX,Math.min(x,maxX))),Math.round(Math.max(-maxY,Math.min(y,maxY))));
    }
    @Override protected void onDraw(android.graphics.Canvas canvas) {
        canvas.save();
        canvas.scale(zoom,zoom,getWidth()/2f,getHeight()/2f);
        super.onDraw(canvas);
        canvas.restore();
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        pinch.onTouchEvent(e);
        taps.onTouchEvent(e);
        return true;
    }
}
