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

/** One renderer per admission. Each entry retrieves freshly verified bytes through its owner. */
public final class ConversationImages implements AutoCloseable {
    public static final class Entry {
        final UUID attachmentId;
        final String mimeType, originalFileName;
        final Consumer<Consumer<byte[]>> fetch;
        final Runnable save;
        public String label() { return originalFileName; }

        public Entry(UUID id, String mime, String name, Consumer<Consumer<byte[]>> fetch, Runnable save) {
            this.attachmentId = id;
            this.mimeType = mime;
            this.originalFileName = name;
            this.fetch = fetch;
            this.save = save;
        }
    }

    private final java.util.function.BooleanSupplier current;
    public ConversationImages(AppCompatActivity host, ConversationScreen screen,
            java.util.function.BooleanSupplier current) {
        this.host = host;
        this.screen = screen;
        this.current = current;
        this.owner = null;
        this.model = null;
        this.worker = null;
        this.save = null;
    }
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
    private long transferId;

    ConversationImages(AppCompatActivity host, DirectChatViewModel model, DirectMediaComposer owner,
                       Executor worker, ConversationScreen screen, Consumer<AttachmentMetadata> save) {
        this.host=host;
        this.current = () -> owner.current() && model.current();
        this.model=model;
        this.owner=owner;
        this.worker=worker;
        this.screen=screen;
        this.save=save;
    }

    boolean valid() { return !closed && current.getAsBoolean() && screen.isShowing(); }
    private int dp(int value) { return Math.round(value * host.getResources().getDisplayMetrics().density); }

    @Override public void close() {
        if (closed) return;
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

    private Entry entry(AttachmentMetadata file) {
        return new Entry(file.attachmentId, file.mimeType, file.originalFileName,
                callback -> fetch(file, callback), () -> { if (valid()) save.accept(file); });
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
        tile.file.fetch.accept(data -> {
            Bitmap decoded=null;
            try { if (data!=null) decoded=decode(data); }
            catch (RuntimeException ignored) { }
            finally { if (data != null) Arrays.fill(data, (byte) 0); }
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
        final Entry file;
        final boolean square;
        final ImageView photo;
        final TextView message;
        boolean started,retry;
        Runnable observed;
        Tile(Entry file, boolean square) {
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
        inline(column, stub, entry(file), observed);
    }

    public void inline(com.nexa.chat.ui.MessageColumn column, TextView stub, Entry file, Runnable observed) {
        var tile=new Tile(file,false);
        var params=(LinearLayout.LayoutParams)stub.getLayoutParams();
        params.width=Math.min(dp(280),Math.round(host.getResources().getDisplayMetrics().widthPixels*.67f));
        params.height=dp(148);
        int pos=column.indexOfChild(stub);
        column.removeView(stub);
        column.addView(tile,pos,params);
        tile.observed=() -> {
            column.observeBubble(tile,observed);
            column.invalidate();
        };
    }

    void gallery(List<AttachmentMetadata> items) {
        List<Entry> entries = new ArrayList<>();
        for (var item : items) entries.add(entry(item));
        showGallery(entries);
    }

    public void showGallery(List<Entry> items) {
        if (!valid()) return;
        var list=screen.destination(R.string.chat_media,true);
        screen.line(list,host.getString(R.string.chat_scope),null);
        LinearLayout row=null;
        int col=0;
        int side=Math.min(dp(820),host.getWindow().getDecorView().getWidth())/3-dp(16);
        list.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            int size = (r-l-v.getPaddingLeft()-v.getPaddingRight())/3-dp(4);
            if (size <= 0 || r-l == or-ol) return;
            for (int i=0; i<list.getChildCount(); i++) {
                if (!(list.getChildAt(i) instanceof LinearLayout)) continue;
                LinearLayout strip = (LinearLayout) list.getChildAt(i);
                for (int k=0; k<strip.getChildCount(); k++) {
                    var tile = strip.getChildAt(k);
                    if (!(tile instanceof Tile)) continue;
                    var params = tile.getLayoutParams();
                    params.width = params.height = size;
                    tile.setLayoutParams(params);
                }
            }
        });
        for (var file:items) {
            if (!"image/png".equals(file.mimeType) && !"image/jpeg".equals(file.mimeType)) {
                if (owner != null && "video/mp4".equals(file.mimeType)) {
                    screen.line(list, host.getString(R.string.v4_play) + " · " + file.originalFileName, () -> {
                        if (valid()) new ScopedVideo(host, screen, this::valid).open(file);
                    });
                }
                if (owner != null && "application/pdf".equals(file.mimeType)) {
                    screen.line(list, host.getString(R.string.media_open_pdf, file.originalFileName),
                            () -> transfer(list, file, true));
                }
                if (owner != null && ("application/pdf".equals(file.mimeType) || "video/mp4".equals(file.mimeType))) {
                    screen.line(list, host.getString(R.string.media_share_item, file.originalFileName),
                            () -> transfer(list, file, false));
                }
                screen.line(list,host.getString(R.string.messaging_attachment_save, file.originalFileName),
                        () -> { if (valid()) file.save.run(); });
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

    private boolean foreground(View origin) {
        return valid() && screen.admitted() && origin.isShown() && origin.hasWindowFocus()
                && host.getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED);
    }

    private void transfer(View origin, Entry file, boolean viewPdf) {
        if (!foreground(origin)) return;
        long request = ++transferId;
        Consumer<byte[]> result = bytes -> host.runOnUiThread(() -> {
            if (request != transferId || !foreground(origin)) {
                ScopedMediaData.erase(bytes);
                return;
            }
            transferId++;
            if (!SharedPhoto.launch(host, this, file.mimeType, bytes, viewPdf))
                Toast.makeText(host, R.string.chat_error, Toast.LENGTH_SHORT).show();
        });
        try { file.fetch.accept(result); }
        catch (RuntimeException failure) { result.accept(null); }
    }

    private void viewer(Entry file,Bitmap bitmap) {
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
                if (label==R.string.chat_save) { file.save.run(); return; }
                transfer(button, file, false);
            });
        }
    }
}
