package com.nexa.chat.feature.messaging.inbox;

import android.Manifest;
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
    private final Button menu;
    private final boolean vi;
    private final ActivityResultLauncher<String> permission;
    private final ActivityResultLauncher<String[]> picker;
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
    private byte[] export;
    private Runnable returning;
    private void resumed(Runnable result) {
        if (closed) return;
        returning=result;
        if (host.getLifecycle().getCurrentState()==Lifecycle.State.RESUMED) onResume(host);
    }
    @Override public void onResume(LifecycleOwner owner) {
        menu.post(() -> {
            if (returning==null || closed || !host.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) return;
            var result=returning;
            returning=null;
            if (active()) result.run();
        });
    }

    PremiumPanel(LinearLayout parent, PremiumInboxWire.Capabilities caps, ServingMessages api,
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
            if(active()) note(ok ? t("Đã cấp quyền. Chọn lại thao tác.","Permission granted. Select again.") :
                    t("Chưa được cấp quyền","Permission denied"));
        });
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
        menu=new Button(host);
        menu.setAllCaps(false);
        menu.setText(t("Đa phương tiện","Media & location"));
        menu.setOnClickListener(v->{
            if(!active() || busy)return;
            var choices=new LinkedHashMap<String,Runnable>();
            if(caps.voice) choices.put(t("Ghi âm","Record voice"),this::record);
            if(caps.location) choices.put(t("Chia sẻ vị trí","Share location"),this::locate);
            if(group && caps.groupMedia){
                choices.put(t("Ảnh hoặc video","Photo or video"),()->photo.launch(
                        new androidx.activity.result.PickVisualMediaRequest.Builder().build()));
                choices.put(t("Chọn tệp","Choose file"),()->picker.launch(formats.toArray(new String[0])));
            }
            choices.put(t("Mở nội dung đã nhận","Open shared content"),this::gallery);
            choose(choices);
        });
        parent.addView(menu);
        host.getLifecycle().addObserver(this);
        menu.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View v){}
            public void onViewDetachedFromWindow(View v){ close(); }
        });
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
        menu.setEnabled(false);
        menu.setText(t("Đang xử lý…","Working…"));
        int ticket=turn;
        worker.execute(()->{
            T value=null;
            try{if(ticket==turn)value=job.call();}catch(Exception ignored){}
            T result=value;
            host.runOnUiThread(()->{
                if(closed)return;
                if(progress!=null){progress.dismiss();progress=null;}
                busy=false;
                menu.setEnabled(true);
                menu.setText(t("Đa phương tiện","Media & location"));
                if(ticket!=turn || !active())return;
                if(result!=null)success.accept(result);
                else note(t("Chưa xác nhận. Kiểm tra lịch sử trước khi thử lại.","Not confirmed. Check history before retrying."));
            });
        });
    }
    private void confirmed(JsonObject result){
        if(result.has("messageId")){refresh.run();note(t("Máy chủ đã lưu","Saved by server"));}
    }
    private boolean allowed(String p){
        if(host.checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED)return true;
        permission.launch(p);return false;
    }
    private void locate(){
        if(!allowed(Manifest.permission.ACCESS_COARSE_LOCATION))return;
        var service=host.getSystemService(LocationManager.class);
        if(!service.isProviderEnabled(LocationManager.NETWORK_PROVIDER)){note(t("Bật vị trí mạng","Enable network location"));return;}
        listener=new LocationListener(){
            public void onLocationChanged(Location l){
                if(listener!=this)return;
                service.removeUpdates(this);listener=null;
                if(!active() || l.isFromMockProvider() || SystemClock.elapsedRealtimeNanos()-l.getElapsedRealtimeNanos()>60000000000L){
                    note(t("Không có vị trí hiện tại","Current location unavailable"));return;
                }
                var point=api.preview(l.getLatitude(),l.getLongitude());
                show(new AlertDialog.Builder(host).setTitle(t("Gửi vị trí này?","Send this location?"))
                        .setMessage(point.latitude+", "+point.longitude).setNegativeButton(android.R.string.cancel,null)
                        .setPositiveButton(t("Gửi","Send"),(d,i)->work(()->api.send(api.location(UUID.randomUUID(),point,true)),PremiumPanel.this::confirmed)));
            }
            public void onStatusChanged(String p,int s,Bundle extras){}
            public void onProviderEnabled(String p){}
            public void onProviderDisabled(String p){}
        };
        try{
            var attempt=listener;
            service.requestSingleUpdate(LocationManager.NETWORK_PROVIDER,attempt,Looper.getMainLooper());
            menu.postDelayed(()->{
                if(listener==attempt){
                    service.removeUpdates(attempt);listener=null;
                    note(t("Không tìm được vị trí","No location fix"));
                }
            },20000);
        }catch(RuntimeException denied){listener=null;note(t("Không có vị trí","Location unavailable"));}
    }
    private void menuFile(Uri uri){
        resumed(()->file(uri));
    }
    private void file(Uri uri){
        if(uri==null || !active() || !"content".equals(uri.getScheme()))return;
        work(()->{
            String mime=host.getContentResolver().getType(uri);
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
                return new AbstractMap.SimpleEntry<>(mime,out.toByteArray());
            }
        },data->preview(data.getKey(),data.getValue()));
    }
    private void preview(String mime,byte[] bytes){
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
        var b=new AlertDialog.Builder(host).setTitle(mime+" · "+bytes.length+" B").setView(box)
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
        if(recording || !allowed(Manifest.permission.RECORD_AUDIO))return;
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
        if(!active())return;
        stopPlayback();
        try{
            track=new AudioTrack(AudioManager.STREAM_MUSIC,16000,AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,bytes.length-44,AudioTrack.MODE_STATIC);
            if(track.write(bytes,44,bytes.length-44)!=bytes.length-44)throw new IllegalStateException();
            track.play();
        }catch(RuntimeException failure){stopPlayback();note(t("Không thể phát","Playback unavailable"));}
    }
    private void stopPlayback(){if(track!=null){track.release();track=null;}}
    private void saveVerified(UUID file,String mime,byte[] bytes){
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
                    String coords=point.get("latitude").getAsDouble()+","+point.get("longitude").getAsDouble();
                    show(new AlertDialog.Builder(host).setMessage(coords).setPositiveButton(t("Bản đồ","Map"),(d,i)->{
                        if(active())try{host.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("geo:"+coords)));}
                        catch(android.content.ActivityNotFoundException missing){note(t("Chưa cài bản đồ","No maps app"));}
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
        if(listener!=null){host.getSystemService(LocationManager.class).removeUpdates(listener);listener=null;}
    }
    @Override public void onDestroy(LifecycleOwner owner){close();}
    private void close(){
        if(closed)return;
        closed=true;onPause(host);export=null;returning=null;
        permission.unregister();picker.unregister();photo.unregister();save.unregister();
        host.getLifecycle().removeObserver(this);
    }
}
