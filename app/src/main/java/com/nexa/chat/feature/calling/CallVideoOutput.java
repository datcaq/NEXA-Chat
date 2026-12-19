package com.nexa.chat.feature.calling;

import android.content.Context;
import android.view.View;
import java.util.List;

/** A binding owns only the views and sinks for one visible panel, never its tracks. */
public interface CallVideoOutput {
    interface Binding extends AutoCloseable {
        List<View> views();
        @Override void close();
    }
    Binding attachVideo(Context themedContext);
}
