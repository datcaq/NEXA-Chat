package com.nexa.chat.feature.messaging.inbox;

import android.Manifest;
import com.nexa.chat.R;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.*;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import androidx.activity.ComponentActivity;
import androidx.activity.result.*;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.lifecycle.*;
import com.google.gson.*;
import com.nexa.chat.feature.messaging.advanced.ServingMessages;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/** Transient controls bound to one admitted window. Nothing goes into saved state. */
final class PremiumPanel implements DefaultLifecycleObserver {
    private final Runnable refresh;
    private final ComponentActivity host;
    private final ServingMessages api;
    private final Executor worker;
    private final BooleanSupplier current;
    private final TextView menu;
    Runnable stopInlineAudio = () -> {};
    private final boolean vi;
    private final ActivityResultLauncher<String> permission;
    private final ActivityResultLauncher<String[]> picker, precision;
    private final ActivityResultLauncher<androidx.activity.result.PickVisualMediaRequest> photo;
    private final ActivityResultLauncher<String> save;
    private final List<String> formats = Arrays.asList("image/jpeg","image/png","application/pdf","video/mp4");
    private boolean busy,closed;
    private volatile boolean recording;
    private final java.util.concurrent.atomic.AtomicInteger uploadPhase = new java.util.concurrent.atomic.AtomicInteger();
    private AlertDialog progress;
    private volatile int turn;
    private AlertDialog dialog;
    private AudioTrack track;
    private LocationListener listener;
    private final Handler fixTimer = new Handler(Looper.getMainLooper());
    private void stopFix() {
        fixTimer.removeCallbacksAndMessages(null);
        LocationListener old = listener;
        listener = null;
        if (old == null) return;
        if (dialog != null) dialog.dismiss();
        try { host.getSystemService(LocationManager.class).removeUpdates(old); }
        catch (SecurityException revoked) { /* Permission was withdrawn. */ }
    }
    private byte[] export;
    private Runnable returning, afterPermission;
    private void resumed(Runnable result) {
        if (closed) return;
        returning=result;
        if (host.getLifecycle().getCurrentState()==Lifecycle.State.RESUMED) onResume(host);
    }
    @Override public void onResume(LifecycleOwner owner) { admissionChanged(); }

    // The picker can return before the renewed membership check and socket echo.
    // Consume its result once, and only inside this window's original admission.
    void admissionChanged() {
        if (returning == null || closed) return;
        menu.post(() -> {
            if (returning == null || !active()) return;
            var result = returning;
            returning = null;
            result.run();
        });
    }

    PremiumPanel(LinearLayout parent, com.nexa.chat.ui.ComposerActions actions, PremiumInboxWire.Capabilities caps, ServingMessages api,
                 Executor worker, BooleanSupplier current, boolean group, Runnable refresh) {
        this.refresh=refresh;
        this.api=api;
        this.worker=worker;
        this.current=current;
        host=(ComponentActivity)parent.getContext();
        vi="vi".equals(host.getResources().getConfiguration().getLocales().get(0).getLanguage());
        var registry=host.getActivityResultRegistry();
        String key=UUID.randomUUID().toString();
        permission=registry.register(key+"p",new ActivityResultContracts.RequestPermission(),ok->{
            Runnable next = afterPermission;
            afterPermission = null;
            if (ok && next != null) resumed(next);
            else if (!ok) resumed(() -> note(host.getString(R.string.fix_denied)));
        });
        precision=registry.register(key+"gps",new ActivityResultContracts.RequestMultiplePermissions(),result->
                resumed(()->{
                    if (Boolean.TRUE.equals(result.get(Manifest.permission.ACCESS_FINE_LOCATION))) locate();
                    else note(host.getString(R.string.fix_missing));
                }));
        picker=registry.register(key+"f",new ActivityResultContracts.OpenDocument(),uri->menuFile(uri));
        photo=registry.register(key+"i",new ActivityResultContracts.PickVisualMedia(),uri->menuFile(uri));
        save=registry.register(key+"s",new ActivityResultContracts.CreateDocument("*/*"),uri->{
            byte[] data=export;
            export=null;
            if(uri!=null && data!=null) resumed(()->work(()->{
                try(var stream=host.getContentResolver().openOutputStream(uri,"wt")) {
                    if(stream==null) throw new IOException();
                    stream.write(data);
                }
                return true;
            },ok->note(t("Đã lưu","Saved"))));
        });
        menu=new TextView(host);
        menu.setGravity(Gravity.CENTER);
        menu.setText(com.nexa.chat.R.string.media_working);
        menu.setVisibility(View.GONE);
        actions.premium(caps.location ? () -> start(this::locate) : null,
                caps.voice ? () -> start(this::record) : null, () -> start(this::gallery));
        if (group && caps.groupMedia) {
            actions.media(() -> start(() -> picker.launch(formats.toArray(new String[0]))),
                    () -> start(() -> visual(false)), () -> start(() -> visual(true)), this::menuFile);
        }
        parent.addView(menu);
        host.getLifecycle().addObserver(this);
        menu.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View v){}
            public void onViewDetachedFromWindow(View v){ close(); }
        });
    }

    private void start(Runnable task) {
        if (active() && !busy && !recording) task.run();
        else if (!closed && !busy) noteUnavailable();
    }
    private void noteUnavailable() {
        Toast.makeText(host,com.nexa.chat.R.string.media_unavailable,Toast.LENGTH_SHORT).show();
    }
    private void visual(boolean image) {
        var filter = image ? ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE
                : ActivityResultContracts.PickVisualMedia.VideoOnly.INSTANCE;
        try {
            photo.launch(new androidx.activity.result.PickVisualMediaRequest.Builder().setMediaType(filter).build());
        } catch (android.content.ActivityNotFoundException | SecurityException missing) {
            picker.launch(image ? new String[]{"image/jpeg", "image/png"} : new String[]{"video/mp4"});
        }
    }

    private String t(String vn,String en){return vi?vn:en;}
    private boolean active(){return !closed && host.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)
            && current.getAsBoolean();}
    private void note(String text){if(active())Toast.makeText(host,text,Toast.LENGTH_SHORT).show();}
    private void show(AlertDialog.Builder builder){
        if(!active())return;
        if(dialog!=null)dialog.dismiss();
        dialog=builder.show();
    }
    private void choose(Map<String,Runnable> options){
        if(options.isEmpty()){note(t("Không có nội dung","No content"));return;}
        var tasks=new ArrayList<>(options.values());
        show(new AlertDialog.Builder(host).setItems(options.keySet().toArray(new String[0]),
                (d,i)->{if(active())tasks.get(i).run();}));
    }
    private <T> void work(Callable<T> job,Consumer<T> success){
        if(!active() || busy)return;
        busy=true;
        menu.setVisibility(View.VISIBLE);
        int ticket=turn;
        worker.execute(()->{
            T value=null;
            try{if(ticket==turn)value=job.call();}catch(Exception ignored){}
            T result=value;
            host.runOnUiThread(()->{
                if(closed)return;
                if(progress!=null){progress.dismiss();progress=null;}
                busy=false;
                menu.setVisibility(View.GONE);
                if(ticket!=turn || !active())return;
                if(result!=null)success.accept(result);
                else note(t("Chưa xác nhận. Kiểm tra lịch sử trước khi thử lại.","Not confirmed. Check history before retrying."));
            });
        });
    }
    private void confirmed(JsonObject result){
        if(result.has("messageId")){refresh.run();note(t("Máy chủ đã lưu","Saved by server"));}
    }
    private boolean allowed(String p, Runnable next){
        if(host.checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED)return true;
        afterPermission=next;
        permission.launch(p);return false;
    }
    private void locate(){
        if(!allowed(Manifest.permission.ACCESS_COARSE_LOCATION, this::locate))return;
        var service=host.getSystemService(LocationManager.class);
        if (listener != null) return;
        if (service == null) { unavailableFix(false); return; }
        if (!service.isProviderEnabled(LocationManager.GPS_PROVIDER)
                && !service.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                && (Build.VERSION.SDK_INT < 31 || !service.isProviderEnabled(LocationManager.FUSED_PROVIDER))) {
            show(new AlertDialog.Builder(host).setMessage(R.string.fix_off)
                    .setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(R.string.nav_settings,(d,i)->{
                        if (!active()) return;
                        try { host.startActivity(new Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)); }
                        catch (android.content.ActivityNotFoundException | SecurityException missing) { unavailableFix(false); }
                    }));
            return;
        }
        boolean gps = service.isProviderEnabled(LocationManager.GPS_PROVIDER);
        boolean precise = host.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        var providers = new java.util.LinkedHashSet<String>();
        if (precise && gps) providers.add(LocationManager.GPS_PROVIDER);
        if (Build.VERSION.SDK_INT >= 31 && service.isProviderEnabled(LocationManager.FUSED_PROVIDER))
            providers.add(LocationManager.FUSED_PROVIDER);
        if (service.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
            providers.add(LocationManager.NETWORK_PROVIDER);
        if (providers.isEmpty()) { unavailableFix(gps && !precise); return; }
        listener=new LocationListener(){
            public void onLocationChanged(Location l){
                if(listener!=this)return;
                if (!active()) { stopFix(); return; }
                long measured = l.getElapsedRealtimeNanos();
                if (!MapTarget.fresh(SystemClock.elapsedRealtimeNanos(), measured, l.isFromMockProvider())) return;
                final MapTarget target;
                try { target = new MapTarget(l.getLatitude(), l.getLongitude()); }
                catch (IllegalArgumentException invalid) { return; }
                stopFix();
                var point = api.preview(l.getLatitude(), l.getLongitude());
                show(new AlertDialog.Builder(host).setTitle(R.string.fix_confirm)
                        .setMessage(target.point).setNegativeButton(android.R.string.cancel,null)
                        .setPositiveButton(R.string.messaging_send,(d,i)->{
                            if (!active()) return;
                            if (!MapTarget.fresh(SystemClock.elapsedRealtimeNanos(), measured, false)
                                    || host.checkSelfPermission(precise ? Manifest.permission.ACCESS_FINE_LOCATION
                                    : Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                                unavailableFix(false);
                                return;
                            }
                            work(()->api.send(api.location(UUID.randomUUID(),point,true)),PremiumPanel.this::confirmed);
                        }));
            }
            public void onStatusChanged(String p,int s,Bundle extras){}
            public void onProviderEnabled(String p){}
            public void onProviderDisabled(String p){
                if (listener != this || !providers.remove(p) || !providers.isEmpty()) return;
                stopFix();
                unavailableFix(gps && !precise);
            }
        };
        var attempt = listener;
        show(new AlertDialog.Builder(host).setMessage(R.string.fix_wait)
                .setNegativeButton(android.R.string.cancel,(d,i)->{if(listener==attempt)stopFix();})
                .setOnCancelListener(d->{if(listener==attempt)stopFix();}));
        // A network fix may be the only usable source indoors. Keep the same
        // freshness, mock, permission and explicit confirmation gates for all fixes.
        Location best = null;
        for (var it = providers.iterator(); it.hasNext();) {
            String provider = it.next();
            try {
                service.requestLocationUpdates(provider, 1000L, 0f, attempt, Looper.getMainLooper());
            } catch (SecurityException | IllegalArgumentException denied) {
                it.remove();
                continue;
            }
            try {
                Location cached = service.getLastKnownLocation(provider);
                if (cached != null && MapTarget.fresh(SystemClock.elapsedRealtimeNanos(),
                        cached.getElapsedRealtimeNanos(), cached.isFromMockProvider())
                        && (best == null || cached.getElapsedRealtimeNanos() > best.getElapsedRealtimeNanos()))
                    best = cached;
            } catch (SecurityException | IllegalArgumentException ignored) {
                // The active request can still deliver a new fix.
            }
        }
        if (providers.isEmpty()) {
            stopFix();
            unavailableFix(gps && !precise);
            return;
        }
        if (best != null) attempt.onLocationChanged(best);
        if (listener == attempt) fixTimer.postDelayed(()->{
            if (listener != attempt) return;
            stopFix();
            unavailableFix(gps && !precise);
        },20000);
    }
    private void unavailableFix(boolean mayRequestGps) {
        if (!active()) return;
        if (!mayRequestGps) { note(host.getString(R.string.fix_missing)); return; }
        show(new AlertDialog.Builder(host).setTitle(com.nexa.chat.R.string.media_gps_prompt)
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(com.nexa.chat.R.string.media_gps_once,(d,i)->{
                    if (active()) precision.launch(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,
                            Manifest.permission.ACCESS_FINE_LOCATION});
                }));
    }
    private void menuFile(Uri uri){
        resumed(()->file(uri));
    }
    private void file(Uri uri){
        if(uri==null || !active() || !"content".equals(uri.getScheme()))return;
        work(()->{
            var resolver = host.getContentResolver();
            String mime=resolver.getType(uri);
            if(mime!=null) mime=mime.trim().toLowerCase(Locale.ROOT);
            String name="";
            String column=android.provider.OpenableColumns.DISPLAY_NAME;
            try(var cursor=resolver.query(uri,new String[]{column},null,null,null)){
                if(cursor!=null && cursor.moveToFirst() && cursor.getColumnIndex(column)>=0) {
                    String raw=cursor.getString(cursor.getColumnIndex(column));
                    if(raw!=null) name=raw.replaceAll("[\\p{C}\\p{Zl}\\p{Zp}]","").trim();
                    if(name.length()>120) name=name.substring(0,120);
                }
            }catch(IllegalArgumentException | UnsupportedOperationException ignored){}
            if(!formats.contains(mime))throw new IOException();
            int max=mime.startsWith("image/")?8:mime.equals("video/mp4")?32:16;
            try(var in=host.getContentResolver().openInputStream(uri)){
                var out=new ByteArrayOutputStream();
                byte[] buf=new byte[32768];
                for(int n;(n=in.read(buf))!=-1;){
                    if(out.size()+n>max*1048576)throw new IOException();
                    out.write(buf,0,n);
                }
                if(out.size()==0)throw new IOException();
                byte[] bytes=out.toByteArray();
                String label=name;
                String contentType=mime;
                return (Runnable)()->preview(contentType,bytes,label);
            }
        },Runnable::run);
    }
    private void preview(String mime,byte[] bytes){ preview(mime,bytes,""); }
    private void preview(String mime,byte[] bytes,String name){
        boolean audio=mime.equals("audio/wav");
        var box=new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        var caption=new EditText(host);
        caption.setSaveEnabled(false);
        caption.setHint(t("Chú thích (tùy chọn)","Optional caption"));
        if(mime.startsWith("image/")){
            var options=new android.graphics.BitmapFactory.Options();
            options.inJustDecodeBounds=true;
            android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
            if(options.outWidth<=0 || options.outHeight<=0 || options.outWidth>32768 || options.outHeight>32768){
                note(t("Ảnh không hợp lệ","Invalid image"));return;
            }
            options.inSampleSize=1;
            while(Math.max(options.outHeight,options.outWidth)/options.inSampleSize>512)options.inSampleSize*=2;
            options.inJustDecodeBounds=false;
            var image=new ImageView(host);
            image.setImageBitmap(android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length,options));
            box.addView(image,new LinearLayout.LayoutParams(-1,host.getResources().getDisplayMetrics().heightPixels/5));
        }
        if(!audio)box.addView(caption);
        var b=new AlertDialog.Builder(host).setTitle((name.isEmpty()?"":name+"\n")+mime+" · "+bytes.length+" B").setView(box)
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(t("Gửi","Send"),(d,i)->{
                    stopPlayback();
                    String text=caption.getText().toString();
                    UUID op=UUID.randomUUID();
                    if (!active() || busy) return;
                    int ticket=turn;
                    uploadPhase.set(1);
                    progress=new AlertDialog.Builder(host).setMessage(t("Đang tải lên…","Uploading…"))
                            .setCancelable(false).setNegativeButton(android.R.string.cancel,(p,k)->{
                                if (!uploadPhase.compareAndSet(1,3))
                                    note(t("Đã chuyển sang bước gửi","Submission already started"));
                            }).show();
                    work(()->{
                        var dto=api.json(api.stage(op,bytes,mime)).getAsJsonObject();
                        if(ticket!=turn || !uploadPhase.compareAndSet(1,2)){
                            api.discard(op,audio);
                            throw new IOException();
                        }
                        return api.send(audio?api.voice(op):api.media(op,
                                Collections.singletonList(UUID.fromString(dto.get("attachmentId").getAsString())),
                                text.trim().isEmpty()?null:text));
                    },this::confirmed);
                });
        if(audio){
            Button play=new Button(host);
            play.setText(t("Nghe lại","Play preview"));
            play.setOnClickListener(v->play(bytes));box.addView(play);
        }
        show(b);
        dialog.setOnDismissListener(d->stopPlayback());
    }
    private void record(){
        stopInlineAudio.run();
        stopPlayback();
        if(recording || !allowed(Manifest.permission.RECORD_AUDIO, this::record))return;
        recording=true;
        int ticket=turn;
        var capture=new java.util.concurrent.atomic.AtomicBoolean();
        show(new AlertDialog.Builder(host).setTitle(t("Đang ghi âm · tối đa 60 giây","Recording · 60 seconds max"))
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(t("Dừng","Stop"),(d,i)->{capture.set(true);recording=false;}));
        dialog.setOnDismissListener(d->recording=false);
        var recorder=dialog;
        work(()->{
            int min=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
            if(min<1 || !recording)throw new IOException();
            var mic=new AudioRecord(MediaRecorder.AudioSource.MIC,16000,AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,Math.max(8192,min));
            try{
                var out=new ByteArrayOutputStream();
                if(!recording || ticket!=turn)throw new IOException();
                mic.startRecording();
                byte[] block=new byte[3200];
                while(recording && ticket==turn && out.size()<1920000){
                    int n=mic.read(block,0,Math.min(block.length,1920000-out.size()));
                    if(n<=0)throw new IOException();
                    out.write(block,0,n);
                }
                return capture.get() || out.size()==1920000 ? ServingMessages.wave(out.toByteArray()) : new byte[0];
            }finally{mic.release();recording=false;host.runOnUiThread(recorder::dismiss);}
        },bytes->{if(bytes.length>0)preview("audio/wav",bytes);});
    }
    private void play(byte[] bytes){
        stopInlineAudio.run();
        stopPlayback();
        if(!active())return;
        try{
            track=new AudioTrack(AudioManager.STREAM_MUSIC,16000,AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,bytes.length-44,AudioTrack.MODE_STATIC);
            if(track.write(bytes,44,bytes.length-44)!=bytes.length-44)throw new IllegalStateException();
            track.play();
        }catch(RuntimeException failure){stopPlayback();note(t("Không thể phát","Playback unavailable"));}
    }
    void stopPlayback(){if(track!=null){track.release();track=null;}}
    void saveVerified(UUID file,String mime,byte[] bytes){
        if(!active() || bytes.length==0)return;
        String ext=mime.equals("image/png")?".png":mime.equals("image/jpeg")?".jpg":
                mime.equals("video/mp4")?".mp4":".pdf";
        String name="NEXA-"+file+ext;
        show(new AlertDialog.Builder(host).setTitle(t("Lưu vào Tải xuống?","Save to Downloads?"))
                .setMessage(name+" · "+bytes.length+" B").setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(t("Lưu","Save"),(dialog,index)->{
                    if(!active())return;
                    if(Build.VERSION.SDK_INT<29){export=bytes;save.launch(name);return;}
                    int start=turn;
                    work(()->{
                        var resolver=host.getContentResolver();
                        var values=new android.content.ContentValues();
                        values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,name);
                        values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE,mime);
                        values.put(android.provider.MediaStore.MediaColumns.IS_PENDING,1);
                        var item=resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
                        if(item==null)throw new IOException();
                        boolean published=false;
                        try{
                            try(var stream=resolver.openOutputStream(item,"w")){
                                if(stream==null)throw new IOException();
                                stream.write(bytes);
                            }
                            try(var fd=resolver.openFileDescriptor(item,"r")){
                                if(fd==null || fd.getStatSize()!=bytes.length)throw new IOException();
                            }
                            if(start!=turn)throw new IOException();
                            api.ensureCurrent();
                            values.clear();
                            values.put(android.provider.MediaStore.MediaColumns.IS_PENDING,0);
                            published=resolver.update(item,values,null,null)==1;
                            if(!published)throw new IOException();
                            return true;
                        }finally{
                            if(!published)resolver.delete(item,null,null);
                        }
                    },ok->note(t("Đã lưu","Saved")));
                }));
    }

    private void gallery(){
        work(api::history,rows->{
            var options=new LinkedHashMap<String,Runnable>();
            for(var item:rows){
                var row=item.getAsJsonObject();
                UUID id=UUID.fromString(row.get("messageId").getAsString());
                String type=row.get(row.has("messageType")?"messageType":"type").getAsString();
                String label="#"+row.get("serverSequence").getAsString()+" · "+type;
                if(type.equals("VOICE"))options.put(label,()->work(()->api.audio(id),this::play));
                if(type.equals("LOCATION"))options.put(label,()->work(()->api.typed(id),point->{
                    final MapTarget target;
                    try {
                        target = new MapTarget(point.get("latitude").getAsDouble(), point.get("longitude").getAsDouble());
                    } catch (RuntimeException invalid) {
                        note(host.getString(com.nexa.chat.R.string.media_map_unavailable));
                        return;
                    }
                    show(new AlertDialog.Builder(host).setMessage(target.point)
                            .setPositiveButton(com.nexa.chat.R.string.media_open_map,(d,i)->{
                                if(active()) MapLauncher.open(host, target);
                            }));
                }));
                if(row.has("attachments") && row.get("attachments").isJsonArray())
                    for(var f:row.getAsJsonArray("attachments")){
                        var file=f.getAsJsonObject();
                        UUID fid=UUID.fromString(file.get("attachmentId").getAsString());
                        String mime=file.get("mimeType").getAsString();
                        options.put(label+" · "+mime+" · "+fid.toString().substring(0,6),
                                ()->work(()->api.download(id,fid),bytes->saveVerified(fid,mime,bytes)));
                    }
            }
            choose(options);
        });
    }
    @Override public void onPause(LifecycleOwner owner){
        turn++;uploadPhase.compareAndSet(1,3);if(progress!=null)progress.dismiss();recording=false;stopPlayback();
        if(dialog!=null)dialog.dismiss();
        stopFix();
    }
    @Override public void onDestroy(LifecycleOwner owner){close();}
    void close(){
        if(closed)return;
        closed=true;onPause(host);export=null;returning=null;afterPermission=null;
        permission.unregister();precision.unregister();picker.unregister();photo.unregister();save.unregister();
        host.getLifecycle().removeObserver(this);
    }
}
