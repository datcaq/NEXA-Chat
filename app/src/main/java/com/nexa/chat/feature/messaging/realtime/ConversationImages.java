package com.nexa.chat.feature.messaging.realtime;

import android.graphics.*;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.media.AttachmentMetadata;
import com.nexa.chat.ui.ConversationScreen;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** Owned by exactly one current DirectMediaComposer. Never shared across grants. */
final class ConversationImages {
    private final DirectMediaComposer owner;
    private final DirectChatViewModel model;
    private final Executor worker;
    private final AppCompatActivity host;
    private final ConversationScreen screen;
    private final Consumer<AttachmentMetadata> save;
    private final android.util.LruCache<UUID,Bitmap> cache = new android.util.LruCache<UUID,Bitmap>(12 << 20) {
        @Override protected int sizeOf(UUID id, Bitmap image) { return image.getAllocationByteCount(); }
    };
    private final Map<UUID,List<Tile>> pending = new HashMap<>();
    private final Map<UUID,Integer> failures = new HashMap<>();
    private final Set<Tile> tiles = Collections.newSetFromMap(new WeakHashMap<>());
    private volatile boolean closed;

    ConversationImages(AppCompatActivity host, DirectChatViewModel model, DirectMediaComposer owner,
                       Executor worker, ConversationScreen screen, Consumer<AttachmentMetadata> save) {
        this.host=host;
        this.model=model;
        this.owner=owner;
        this.worker=worker;
        this.screen=screen;
        this.save=save;
    }

    boolean valid() { return !closed && owner.current() && model.current() && screen.isShowing(); }
    private int dp(int value) { return Math.round(value * host.getResources().getDisplayMetrics().density); }

    void close() {
        closed = true;
        screen.resetPages();
        for (Tile tile : tiles) tile.clearImage();
        tiles.clear();
        pending.clear();
        failures.clear();
        cache.evictAll();
        SharedPhoto.retire(this);
    }

    private static Bitmap decode(byte[] data) {
        var opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data,0,data.length,opts);
        int w=opts.outWidth,h=opts.outHeight;
        if (w<=0 || h<=0 || (long)w*h > 100_000_000L) return null;
        opts.inJustDecodeBounds=false;
        opts.inSampleSize=1;
        while (Math.max(w,h)/opts.inSampleSize > 1280) opts.inSampleSize*=2;
        return BitmapFactory.decodeByteArray(data,0,data.length,opts);
    }

    private void fetch(AttachmentMetadata file, Consumer<byte[]> result) {
        if (!valid()) return;
        if (!model.downloadMedia(owner.client,file,worker,bytes -> {
            if (!valid()) { bytes.close(); return; }
            worker.execute(() -> {
                byte[] raw = null;
                try (bytes) {
                    var buffer = new okio.Buffer();
                    bytes.writeTo(buffer);
                    raw = buffer.readByteArray();
                } catch (java.io.IOException | RuntimeException ignored) { }
                result.accept(raw);
            });
        }, error -> result.accept(null))) result.accept(null);
    }

    private void load(Tile tile) {
        if (!valid() || !tile.isShown()) return;
        UUID id=tile.file.attachmentId;
        Bitmap image=cache.get(id);
        if (image!=null) { tile.render(image); return; }
        if (failures.containsKey(id) && !tile.retry) { tile.render(null); return; }
        tile.retry=false;
        boolean inFlight = pending.containsKey(id);
        var waiters=pending.computeIfAbsent(id,k -> new ArrayList<>());
        waiters.add(tile);
        if (inFlight) return;
        fetch(tile.file, data -> {
            Bitmap decoded=null;
            try { if (data!=null) decoded=decode(data); }
            catch (RuntimeException ignored) { }
            Bitmap bitmap=decoded;
            host.runOnUiThread(() -> {
                if (!valid()) return;
                var listeners=pending.remove(id);
                if (bitmap!=null) {
                    cache.put(id,bitmap);
                    failures.remove(id);
                } else failures.merge(id,1,Integer::sum);
                if (listeners!=null) for (Tile target:listeners)
                    if (target.isAttachedToWindow()) target.render(bitmap);
            });
        });
    }

    final class Tile extends FrameLayout {
        final AttachmentMetadata file;
        final boolean square;
        final ImageView photo;
        final TextView message;
        boolean started,retry;
        Runnable observed;
        Tile(AttachmentMetadata file, boolean square) {
            super(host);
            this.file=file;
            this.square=square;
            tiles.add(this);
            setBackgroundResource(R.drawable.nx_entry);
            setOutlineProvider(new ViewOutlineProvider(){
                @Override public void getOutline(View v, Outline o) { o.setRoundRect(0,0,v.getWidth(),v.getHeight(),dp(18)); }
            });
            setClipToOutline(true);
            photo=new ImageView(host.getApplicationContext());
            photo.setScaleType(square ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
            addView(photo,-1,-1);
            message=new TextView(host);
            message.setGravity(Gravity.CENTER);
            message.setTextColor(host.getColor(R.color.home_accent));
            message.setText(R.string.chat_loading);
            addView(message,-1,-1);
            setContentDescription(host.getString(R.string.chat_image));
            setWillNotDraw(false);
        }
        private final ViewTreeObserver.OnScrollChangedListener scroll = this::onScroll;
        private void onScroll() {
            if (!getLocalVisibleRect(new Rect()) && photo.getDrawable() != null) {
                clearImage();
                started=false;
            }
            if (!started) invalidate();
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            getViewTreeObserver().addOnScrollChangedListener(scroll);
        }

        @Override protected void onDetachedFromWindow() {
            getViewTreeObserver().removeOnScrollChangedListener(scroll);
            clearImage();
            var waiting = pending.get(file.attachmentId);
            if (waiting != null) waiting.remove(this);
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            if (!started && getLocalVisibleRect(new Rect())) {
                started=true;
                post(() -> { if (isShown()) load(this); else started=false; });
            }
        }
        @Override protected void onVisibilityChanged(View v,int visibility) {
            super.onVisibilityChanged(v,visibility);
            if (visibility==VISIBLE) invalidate();
        }
        void clearImage() { photo.setImageDrawable(null); setOnClickListener(null); }
        void render(Bitmap image) {
            if (image==null) {
                boolean again=failures.getOrDefault(file.attachmentId,0)<2;
                message.setText(again ? R.string.messaging_realtime_retry : R.string.chat_error);
                setContentDescription(message.getText());
                setOnClickListener(again ? v -> {
                    if (!valid() || failures.getOrDefault(file.attachmentId,0)>=2) return;
                    setOnClickListener(null);
                    message.setText(R.string.chat_loading);
                    retry=true;
                    load(this);
                } : null);
                return;
            }
            setContentDescription(host.getString(R.string.chat_image));
            message.setVisibility(GONE);
            photo.setImageBitmap(image);
            if (!square) {
                var params=getLayoutParams();
                int limit = Math.round(host.getResources().getDisplayMetrics().heightPixels*.38f);
                params.height=Math.max(dp(48),Math.min(limit,Math.round(params.width*image.getHeight()/(float)image.getWidth())));
                View parent = getParent() instanceof View ? (View)getParent() : null;
                View viewport = parent != null && parent.getParent() instanceof ScrollView ? (View) parent.getParent() : null;
                boolean following = viewport != null && !viewport.canScrollVertically(1);
                setLayoutParams(params);
                if (following) screen.bottom();
            }
            setOnClickListener(v -> { if (valid() && isShown()) viewer(file,image); });
            if (observed!=null) observed.run();
        }
    }

    void inline(com.nexa.chat.ui.MessageColumn column, TextView stub, AttachmentMetadata file,
                Runnable observed) {
        var tile=new Tile(file,false);
        var params=(LinearLayout.LayoutParams)stub.getLayoutParams();
        params.width=Math.min(dp(280),Math.round(host.getResources().getDisplayMetrics().widthPixels*.67f));
        params.height=dp(148);
        int pos=column.indexOfChild(stub);
        column.removeView(stub);
        column.addView(tile,pos,params);
        tile.observed=() -> column.observeBubble(tile,observed);
    }

    void gallery(List<AttachmentMetadata> items) {
        if (!valid()) return;
        var list=screen.destination(R.string.chat_media,true);
        screen.line(list,host.getString(R.string.chat_scope),null);
        LinearLayout row=null;
        int col=0;
        int side=Math.min(dp(820),host.getWindow().getDecorView().getWidth())/3-dp(16);
        for (var file:items) {
            if (file.mediaType!=AttachmentMetadata.Kind.IMAGE) {
                screen.line(list,file.originalFileName,() -> save.accept(file));
                col=0;
                continue;
            }
            if (col==0) { row=new LinearLayout(host); list.addView(row); }
            var lp=new LinearLayout.LayoutParams(side,side);
            lp.setMargins(dp(2),dp(2),dp(2),dp(2));
            row.addView(new Tile(file,true),lp);
            col=(col+1)%3;
        }
    }

    private void viewer(AttachmentMetadata file,Bitmap bitmap) {
        var root=screen.destination(R.string.chat_image,false);
        var image=new ZoomPhoto(host);
        image.setImageBitmap(bitmap);
        root.addView(image,new LinearLayout.LayoutParams(-1,0,1));
        var actions=new LinearLayout(host);
        root.addView(actions);
        for (int label:new int[]{R.string.chat_save,R.string.chat_share}) {
            var button=new Button(host);
            button.setText(label);
            com.nexa.chat.ui.ChatStyle.action(button,0,false);
            actions.addView(button,new LinearLayout.LayoutParams(0,-2,1));
            button.setOnClickListener(v -> {
                if (!valid()) return;
                if (label==R.string.chat_save) { save.accept(file); return; }
                button.setEnabled(false);
                fetch(file, bytes -> host.runOnUiThread(() -> {
                    if (!valid() || !button.isShown() || !host.hasWindowFocus()) return;
                    button.setEnabled(true);
                    if (bytes==null) {
                        Toast.makeText(host,R.string.chat_error,Toast.LENGTH_SHORT).show();
                        return;
                    }
                    SharedPhoto.share(host,this,file.mimeType,bytes);
                }));
            });
        }
    }
}
