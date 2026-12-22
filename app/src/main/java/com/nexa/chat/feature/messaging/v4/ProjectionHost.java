package com.nexa.chat.feature.messaging.v4;

import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.util.function.*;
import okhttp3.*;

public final class ProjectionHost {
    private final ForegroundAuthSession auth;
    private final Scope scope;
    private final OkHttpClient template;
    private final HttpUrl origin;
    private final BooleanSupplier current;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());

    public ProjectionHost(ForegroundAuthSession auth, Scope scope, OkHttpClient template,
                          HttpUrl origin, BooleanSupplier current) {
        this.auth=auth;
        this.scope=scope;
        this.template=template;
        this.origin=origin;
        this.current=current;
    }

    public boolean live() {
        return current.getAsBoolean() && auth.serverSessionId(scope.account(),scope.epoch())
                .filter(scope.sessionId()::equals).isPresent();
    }

    public PrivateProjection attach(BooleanSupplier lineage, Runnable clear, IntConsumer denied) {
        return PrivateProjection.attach(auth,scope,template,origin,
                () -> live() && lineage.getAsBoolean(),main::post,clear,denied);
    }

    public PrivateProjection image(String ref, BooleanSupplier lineage, Runnable clear,
                                  Consumer<android.graphics.Bitmap> show) {
        long[] generation = {0};
        var slot = attach(lineage, () -> { generation[0]++; clear.run(); }, status -> clear.run());
        slot.avatar(ref, bytes -> {
            long ticket=generation[0];
            android.os.AsyncTask.THREAD_POOL_EXECUTOR.execute(() -> {
                var options=new android.graphics.BitmapFactory.Options();
                options.inJustDecodeBounds=true;
                android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
                int size=Math.max(options.outWidth,options.outHeight);
                if (size<1 || size>8192 || !("image/jpeg".equals(options.outMimeType)
                        || "image/png".equals(options.outMimeType))) return;
                options.inSampleSize=1;
                while(size/options.inSampleSize>256) options.inSampleSize*=2;
                options.inJustDecodeBounds=false;
                var bitmap=android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
                if(bitmap!=null) main.post(() -> {
                    if(ticket==generation[0] && live() && lineage.getAsBoolean()) show.accept(bitmap);
                });
            });
        });
        return slot;
    }
}
