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
        final long size;
        public String label() { return originalFileName; }

        public Entry(UUID id, String mime, String name, Consumer<Consumer<byte[]>> fetch, Runnable save) {
            this(id,mime,name,0,fetch,save);
        }
        public Entry(UUID id, String mime, String name, long size, Consumer<Consumer<byte[]>> fetch, Runnable save) {
            this.size = size;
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
    private final Map<UUID,Long> durations = new HashMap<>();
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
        durations.clear();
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

    Entry entry(AttachmentMetadata file) {
        return new Entry(file.attachmentId, file.mimeType, file.originalFileName, file.sizeBytes,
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
        if (!valid() || !tile.isShown()) { tile.started=false;return; }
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
            long duration = 0;
            try {
                if (data!=null && tile.video) {
                    var retriever = new android.media.MediaMetadataRetriever();
                    try (var source = ScopedMediaData.take("video/mp4",data)) {
                        if (source != null) {
                            retriever.setDataSource(new android.media.MediaDataSource() {
                                @Override public int readAt(long pos, byte[] dst, int off, int len) { return source.read(pos,dst,off,len); }
                                @Override public long getSize() { return source.size(); }
                                @Override public void close() { source.close(); }
                            });
                            duration=Long.parseLong(retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION));
                            if(duration>0) {
                                if (android.os.Build.VERSION.SDK_INT>=27)
                                    decoded=retriever.getScaledFrameAtTime(0,
                                            android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,720,720);
                                else {
                                    int w=Integer.parseInt(retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
                                    int h=Integer.parseInt(retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
                                    if(w>0 && h>0 && (long)w*h<=4_194_304)
                                        decoded=retriever.getFrameAtTime(0,android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                                }
                            }
                        }
                    } finally {retriever.release();}
                } else if (data!=null) decoded=decode(data);
            } catch (Exception ignored) { }
            finally { ScopedMediaData.erase(data); }
            long millis=duration;
            Bitmap bitmap=decoded;
            host.runOnUiThread(() -> {
                var listeners=pending.remove(id);
                if (!valid()) {
                    if(listeners!=null)for(Tile t:listeners){t.started=false;t.invalidate();}
                    return;
                }
                if (bitmap!=null) {
                    if(millis>0) durations.put(id,millis);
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
        final boolean square, video;
        TextView duration;
        ImageView play;
        final ImageView photo;
        final TextView message;
        boolean started,retry;
        Runnable observed;
        Tile(Entry file, boolean square) {
            super(host);
            this.file=file;
            this.square=square;
            video="video/mp4".equals(file.mimeType);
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
            setContentDescription(host.getString(video ? R.string.v4_play : R.string.chat_image));
            if(video){
                play=new ImageView(host);
                play.setImageResource(android.R.drawable.ic_media_play);
                play.setColorFilter(Color.WHITE);
                play.setPadding(dp(9),dp(9),dp(9),dp(9));
                play.setBackground(pill());
                play.setVisibility(GONE);
                addView(play,new FrameLayout.LayoutParams(dp(48),dp(48),Gravity.CENTER));
                duration=new TextView(host);
                duration.setTextColor(Color.WHITE);
                duration.setBackground(pill());
                duration.setTextSize(12);
                duration.setPadding(dp(7),dp(2),dp(7),dp(2));
                duration.setVisibility(GONE);
                var badge=new FrameLayout.LayoutParams(-2,-2,Gravity.END|Gravity.BOTTOM);
                badge.setMarginEnd(dp(8));badge.bottomMargin=dp(8);
                addView(duration,badge);
            }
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
            clearImage();started=false;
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
        private android.graphics.drawable.GradientDrawable pill(){
            var shape=new android.graphics.drawable.GradientDrawable();
            shape.setColor(0xb0000000); shape.setCornerRadius(dp(32)); return shape;
        }
        void clearImage() {
            photo.setImageDrawable(null); setOnClickListener(null);
            if(video){play.setVisibility(GONE);duration.setVisibility(GONE);}
            message.setVisibility(VISIBLE);message.setText(R.string.chat_loading);
        }
        void render(Bitmap image) {
            if (image==null) {
                message.setVisibility(VISIBLE);
                boolean again=valid();
                message.setText(again ? R.string.messaging_realtime_retry : R.string.chat_error);
                setContentDescription(message.getText());
                setOnClickListener(again ? v -> {
                    if (!valid()) return;
                    setOnClickListener(null);
                    message.setText(R.string.chat_loading);
                    retry=true;
                    load(this);
                } : null);
                return;
            }
            if(video){
                long ms=durations.getOrDefault(file.attachmentId,0L);
                if(ms<=0){render(null);return;}
                duration.setText(android.text.format.DateUtils.formatElapsedTime((ms+999)/1000));
                duration.setVisibility(VISIBLE);play.setVisibility(VISIBLE);
                setContentDescription(host.getString(R.string.v4_play)+" · "+duration.getText());
            } else setContentDescription(host.getString(R.string.chat_image));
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
            setOnClickListener(v -> {
                if(!foreground(this)) return;
                if(video) new ScopedVideo(host,screen,ConversationImages.this::valid).open(file);
                else viewer(file,image);
            });
            if (observed!=null) { Runnable done=observed; observed=null; done.run(); }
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

    /** Runs of images become rows of two tiles. A document or video ends that run. */
    public void parts(com.nexa.chat.ui.MessageColumn column, TextView anchor, List<Entry> files, Runnable observed) {
        int pos=column.indexOfChild(anchor)+1;
        if(pos<1 || files.isEmpty()) return;
        var style=(LinearLayout.LayoutParams)anchor.getLayoutParams();
        int width=Math.min(dp(280),Math.round(host.getResources().getConfiguration().screenWidthDp*
                host.getResources().getDisplayMetrics().density*.65f));
        Runnable[] pending={observed};
        int[] left={files.size()};
        Runnable part=()->{ if(--left[0]==0 && pending[0]!=null){pending[0].run();pending[0]=null;} };
        for(int index=0; index<files.size();){
            Entry f=files.get(index++);
            boolean image=f.mimeType.startsWith("image/");
            boolean pair=image && index<files.size() && files.get(index).mimeType.startsWith("image/");
            var layout=new LinearLayout.LayoutParams(width,-2);
            layout.gravity=style.gravity;
            layout.setMarginStart(style.getMarginStart());layout.setMarginEnd(style.getMarginEnd());
            layout.topMargin=dp(3);layout.bottomMargin=dp(2);
            if(pair){
                var grid=new LinearLayout(host);
                layout.height=Math.max(dp(48),width/2-dp(2));
                column.addView(grid,pos++,layout);
                column.typedCard(anchor,grid);
                int[] ready={2};
                for (var entry:Arrays.asList(f,files.get(index++))){
                    var tile=new Tile(entry,true);
                    var cell=new LinearLayout.LayoutParams(0,-1,1f);
                    cell.setMarginEnd(dp(2));grid.addView(tile,cell);
                    tile.setOnLongClickListener(v->anchor.performLongClick());
                    tile.observed=()->{
                        if(--ready[0]==0){
                            column.observeBubble(grid,()->{part.run();part.run();});column.invalidate();
                        }
                    };
                }
                continue;
            }
            if(image || "video/mp4".equals(f.mimeType)){
                var tile=new Tile(f,false);
                layout.height=dp(148);
                column.addView(tile,pos++,layout);
                column.typedCard(anchor,tile);
                tile.setOnLongClickListener(v->anchor.performLongClick());
                tile.observed=()->{column.observeBubble(tile,part);column.invalidate();};
                if(image) continue;
                layout=new LinearLayout.LayoutParams(style);
                layout.width=width; layout.height=-2;
            }
            var card=new LinearLayout(host);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.nx_entry);
            card.setPadding(dp(10),dp(6),dp(10),dp(4));
            boolean pdf="application/pdf".equals(f.mimeType);
            var name=new TextView(host);
            name.setTextAppearance(R.style.NexaBody);
            name.setTextColor(host.getColor(R.color.home_text));
            String format=pdf ? "PDF" : "MP4";
            name.setText((f.originalFileName==null?"":f.originalFileName+"\n")+format+" · "+
                    android.text.format.Formatter.formatShortFileSize(host,f.size));
            name.setCompoundDrawablesRelativeWithIntrinsicBounds(pdf?R.drawable.nx_pdf:R.drawable.nx_video,0,0,0);
            name.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(name.getCurrentTextColor()));
            name.setCompoundDrawablePadding(dp(8));name.setGravity(Gravity.CENTER_VERTICAL);
            card.addView(name);
            var actions=new LinearLayout(host);card.addView(actions);
            for(int label:new int[]{R.string.media_download,R.string.media_share}){
                var button=new Button(host);
                com.nexa.chat.ui.ChatStyle.action(button,0,false);
                button.setText(label);
                actions.addView(button,new LinearLayout.LayoutParams(0,-2,1));
                button.setOnClickListener(v->{
                    if(!foreground(v))return;
                    if(label==R.string.media_download)f.save.run();
                    else transfer(v,f,false);
                });
            }
            name.setMinHeight(dp(48));
            name.setOnLongClickListener(v->anchor.performLongClick());
            name.setOnClickListener(v->{
                if(!foreground(v))return;
                if(pdf)transfer(v,f,true);
                else new ScopedVideo(host,screen,this::valid).open(f);
            });
            card.setOnLongClickListener(v->anchor.performLongClick());
            column.addView(card,pos++,layout);
            column.typedCard(anchor,card);
            if(pdf)column.observeBubble(card,part);
        }
        column.invalidate();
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
