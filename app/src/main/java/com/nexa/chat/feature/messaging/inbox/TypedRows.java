package com.nexa.chat.feature.messaging.inbox;

import android.content.*;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.*;
import com.google.gson.JsonObject;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.advanced.ServingMessages;
import com.nexa.chat.feature.messaging.realtime.ConversationImages;
import com.nexa.chat.ui.ConversationScreen;
import com.nexa.chat.ui.MessageColumn;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.*;

/** UI projection for exactly one negotiated admission. A classic GROUP body alone cannot tell a
 * caption from text. Match canonical rows before exposing a control, a preview or a read event. */
public final class TypedRows implements AutoCloseable, DefaultLifecycleObserver {
    private final AppCompatActivity host;
    private final ServingMessages api;
    private final Executor worker;
    private final BooleanSupplier current;
    private final PremiumPanel panel;
    private final ConversationScreen screen;
    private final ConversationImages images;
    private final InlineVoice voice;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Map<UUID,Binding> queued=new LinkedHashMap<>();
    private final Map<UUID,JsonObject> metadata=new HashMap<>(), legacy=new HashMap<>(), details=new HashMap<>();
    private boolean fetching, refreshPosted;
    private void refreshLabels(MessageColumn column){
        if(refreshPosted)return;
        refreshPosted=true;
        main.post(()->{
            refreshPosted=false;
            if(active() && column.isAttachedToWindow())column.typedChanged();
        });
    }
    private volatile boolean closed;
    private final boolean group;

    TypedRows(AppCompatActivity host, ConversationScreen screen, ServingMessages api, Executor worker,
              BooleanSupplier current, PremiumPanel panel, boolean group) {
        this.host=host; this.api=api; this.worker=worker; this.current=current;
        this.screen=screen; this.panel=panel; this.group=group;
        // SharedPhoto can consult this on its provider thread. Never touch activity lifecycle,
        // mutate the UI reader or resolve a new admission from a binder callback.
        images=new ConversationImages(host,screen,()->!closed && api.currentAdmission());
        voice=new InlineVoice(host,worker,api,this::active,()->{if(panel!=null)panel.stopPlayback();});
        if(panel!=null)panel.stopInlineAudio=voice::stop;
        host.getLifecycle().addObserver(this);
    }

    boolean mountedOn(ConversationScreen target){return !closed && screen==target;}

    private boolean active(){
        return !closed && current.getAsBoolean() && screen.isShowing() && screen.admitted()
                && host.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED);
    }

    public static boolean fallback(String body){
        return body==null || "[Attachment]".equals(body) || "[VOICE]".equals(body) || "[LOCATION]".equals(body);
    }

    public void bind(MessageColumn column, TextView anchor, UUID id, long sequence, UUID sender,
                     String original, boolean mine, Runnable observed, Consumer<JsonObject> restore) {
        var binding=new Binding(column,anchor,id,sequence,sender,original,mine,observed,restore);
        if(fallback(original)) column.actionMenu(anchor,binding::valid);
        var row=metadata.get(id);
        if(row!=null && binding.valid()) binding.render(row);
        else {
            queued.put(id,binding);
            if(!fetching && queued.size()==1)main.post(this::lookup);
        }
    }

    private void lookup(){
        if(fetching || queued.isEmpty() || !active())return;
        var batch=new LinkedHashMap<>(queued);
        queued.clear();
        fetching=true;
        worker.execute(()->{
            var result=new HashMap<UUID,JsonObject>();
            var media=new HashMap<UUID,JsonObject>();
            Map<UUID,JsonObject> files=new HashMap<>();
            try{
                for(var element:api.history()){
                    var row=element.getAsJsonObject();
                    var id=UUID.fromString(row.get("messageId").getAsString());
                    Binding b=batch.get(id);
                    if(b==null || b.sender==null || !b.sender.toString().equals(row.get("senderId").getAsString())
                            || !Long.toString(b.sequence).equals(row.get("serverSequence").getAsString())) continue;
                    result.put(id,row);
                    if(!group && "MEDIA".equals(row.get("type").getAsString()))media.put(id,row);
                }
                if(!media.isEmpty())files=api.directFiles(media);
            }catch(Exception ignored){ /* Existing messages and other media types remain usable. */ }
            Map<UUID,JsonObject> restored=files;
            main.post(()->{
                fetching=false;
                if(!active()){
                    if(!closed) batch.forEach(queued::putIfAbsent);
                    return;
                }
                metadata.putAll(result);legacy.putAll(restored);
                for(var b:batch.values()) {
                    var newer=queued.remove(b.id);
                    if(newer!=null)b=newer;
                    if(b.valid())b.render(metadata.get(b.id));
                }
                lookup();
            });
        });
    }

    private final class Binding {
        final MessageColumn column;
        final TextView anchor;
        final UUID id,sender;
        final long sequence;
        final boolean mine;
        final String original;
        final Runnable observed;
        final Consumer<JsonObject> restore;
        Binding(MessageColumn column,TextView anchor,UUID id,long sequence,UUID sender,
                String original,boolean mine,Runnable observed,Consumer<JsonObject> restore){
            this.column=column;this.anchor=anchor;this.id=id;this.sequence=sequence;this.sender=sender;
            this.original=original;this.mine=mine;this.observed=observed;this.restore=restore;
        }
        boolean valid(){return anchor.getParent()==column && anchor.getVisibility()==View.VISIBLE && active();}
        void fail(){
            if(!valid())return;
            if(!fallback(original) && !metadata.containsKey(id)){
                // Classic text was already admitted. A failed enrichment cannot redact it.
                anchor.setText(original);
                column.observeBubble(anchor,observed);column.invalidate();return;
            }
            anchor.setText(fallback(original) ? host.getString(R.string.media_unavailable)
                    : original+"\n"+host.getString(R.string.media_unavailable));
            anchor.append(" · "+host.getString(R.string.messaging_retry));
            refreshLabels(column);
            anchor.setOnClickListener(v->{
                if(!valid())return;
                anchor.setOnClickListener(null);anchor.setText(R.string.chat_loading);
                metadata.remove(id);legacy.remove(id);details.remove(id);
                queued.put(id,this);lookup();
            });
        }
        void render(JsonObject row){
            if(!valid())return;
            try{
                if(row==null || !sender.toString().equals(row.get("senderId").getAsString())
                        || !Long.toString(sequence).equals(row.get("serverSequence").getAsString())){fail();return;}
                String kind=row.get(group?"messageType":"type").getAsString();
                if("TEXT".equals(kind)){
                    String body=row.get("body").getAsString();
                    if(!body.equals(original)){fail();return;}
                    if(!body.contentEquals(anchor.getText())){anchor.setText(body);refreshLabels(column);}
                    column.observeBubble(anchor,observed);column.invalidate();return;
                }
                column.actionMenu(anchor,this::valid);
                if("MEDIA".equals(kind)){
                    if(!group){
                        if(restore!=null && legacy.containsKey(id))restore.accept(legacy.get(id));else fail();
                    } else files(row);
                    return;
                }
                if(!"LOCATION".equals(kind) && !"VOICE".equals(kind)){fail();return;}
                anchor.setText("VOICE".equals(kind) ? R.string.media_voice_message : R.string.media_location);
                refreshLabels(column);
                if(details.containsKey(id)) detail(kind,details.get(id));
                else {
                    anchor.append(" · "+host.getString(R.string.chat_loading));
                    // Load sensitive details only for rows actually brought into the viewport.
                    column.observeBubble(anchor,()->{
                        if(!valid())return;
                        worker.execute(()->{
                            JsonObject value=null;
                            try{value=api.typed(id);}catch(Exception ignored){}
                            JsonObject dto=value;
                            main.post(()->{
                                if(!valid())return;
                                if(dto==null){fail();return;}
                                details.put(id,dto);detail(kind,dto);
                            });
                        });
                    });
                    column.invalidate();
                }
            }catch(RuntimeException unavailable){fail();}
        }
        void detail(String kind,JsonObject dto){
            try{
                if(!valid() || !kind.equals(dto.get("kind").getAsString())){fail();return;}
                boolean location="LOCATION".equals(kind);
                anchor.setText(location ? R.string.media_location : R.string.media_voice_message);
                anchor.setCompoundDrawablesRelativeWithIntrinsicBounds(location?R.drawable.nx_location:R.drawable.nx_voice,0,0,0);
                anchor.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(anchor.getCurrentTextColor()));
                anchor.setCompoundDrawablePadding(dp(7));
                var card=location ? location(dto) : voice.view(id,dto,mine);
                var p=new LinearLayout.LayoutParams((LinearLayout.LayoutParams)anchor.getLayoutParams());
                p.width=Math.min(dp(280),dp((int)(host.getResources().getConfiguration().screenWidthDp*.65f)));
                p.height=-2;p.topMargin=dp(2);
                boolean follow=following();
                column.addView(card,column.indexOfChild(anchor)+1,p);
                card.setOnLongClickListener(v->anchor.performLongClick());
                column.typedCard(anchor,card);
                refreshLabels(column);column.observeBubble(card,observed);column.invalidate();
                if(follow)screen.bottom();
            }catch(RuntimeException malformed){fail();}
        }
        boolean following(){
            return column.getParent() instanceof ScrollView && !((ScrollView)column.getParent()).canScrollVertically(1);
        }
        int dp(int v){return Math.round(v*host.getResources().getDisplayMetrics().density);}
        View location(JsonObject dto){
            double lat=dto.get("latitude").getAsDouble(),lon=dto.get("longitude").getAsDouble();
            if(!Double.isFinite(lat)||!Double.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180)throw new IllegalArgumentException();
            String point=Double.toString(lat)+","+Double.toString(lon);
            var card=new LinearLayout(host);card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.nx_entry);card.setPadding(dp(10),dp(8),dp(10),dp(4));
            var coords=new TextView(host);coords.setTextColor(host.getColor(R.color.home_text));
            coords.setText(point);coords.setTextDirection(View.TEXT_DIRECTION_LTR);coords.setSaveEnabled(false);
            card.addView(coords);
            var map=new Button(host);com.nexa.chat.ui.ChatStyle.action(map,R.drawable.nx_location,false);
            map.setText(R.string.media_open_map);
            map.setOnClickListener(v->{
                if(!valid()||!v.isShown()||!v.hasWindowFocus())return;
                try{host.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("geo:"+point+"?q="+Uri.encode(point))));}
                catch(ActivityNotFoundException|SecurityException unavailable){
                    Toast.makeText(host,R.string.media_map_unavailable,Toast.LENGTH_SHORT).show();
                }
            });
            card.addView(map);return card;
        }

        void files(JsonObject row){
            var list=row.getAsJsonArray("attachments");
            if(list==null || list.size()==0 || list.size()>8){fail();return;}
            var items=new ArrayList<ConversationImages.Entry>();
            var ids=new HashSet<UUID>();
            for(var e:list){
                var file=e.getAsJsonObject();
                var fid=UUID.fromString(file.get("attachmentId").getAsString());
                var mime=file.get("mimeType").getAsString();
                long size=file.get("sizeBytes").getAsLong();
                String sha=file.get("checksum").getAsString();
                if(!ids.add(fid) || size<=0 || size>33554432 || !sha.matches("[0-9a-f]{64}")
                        || !List.of("image/jpeg","image/png","application/pdf","video/mp4").contains(mime)){
                    fail();return;
                }
                Consumer<Consumer<byte[]>> fetch=callback->{
                    if(!active()){callback.accept(null);return;}
                    worker.execute(()->{
                        byte[] result=null;
                        try{
                            var bytes=api.download(id,fid);
                            if(bytes.length==size && sha.equals(ServingMessages.sha(bytes)))result=bytes;
                            else Arrays.fill(bytes,(byte)0);
                        }catch(Exception ignored){}
                        callback.accept(result);
                    });
                };
                items.add(new ConversationImages.Entry(fid,mime,null,size,fetch,()->{
                    if(!active() || panel==null)return;
                    Toast.makeText(host,R.string.chat_loading,Toast.LENGTH_SHORT).show();
                    fetch.accept(bytes->main.post(()->{
                        if(!active()){if(bytes!=null)Arrays.fill(bytes,(byte)0);return;}
                        if(bytes==null)Toast.makeText(host,R.string.messaging_media_error,Toast.LENGTH_SHORT).show();
                        else panel.saveVerified(fid,mime,bytes);
                    }));
                }));
            }
            String mime=list.get(0).getAsJsonObject().get("mimeType").getAsString();
            boolean caption=row.has("body") && !row.get("body").isJsonNull() && !row.get("body").getAsString().isEmpty();
            String label=host.getString(mime.startsWith("image/") ? R.string.chat_image :
                    "video/mp4".equals(mime) ? R.string.inbox_video : R.string.projection_file);
            anchor.setText(caption ? row.get("body").getAsString() : items.size()>1 ? label+" · "+items.size() : label);
            boolean follow=following();
            int[] remaining={caption?2:1};
            Runnable seen=()->{if(valid() && --remaining[0]==0)observed.run();};
            if(caption)column.observeBubble(anchor,seen);
            images.parts(column,anchor,items,seen);refreshLabels(column);
            if(follow)screen.bottom();
        }
    }

    @Override public void onResume(LifecycleOwner owner){main.post(this::lookup);}
    @Override public void onPause(LifecycleOwner owner){voice.stop();}
    @Override public void onDestroy(LifecycleOwner owner){close();}
    @Override public void close(){
        if(closed)return;
        closed=true;voice.stop();images.close();
        host.getLifecycle().removeObserver(this);
        queued.clear();metadata.clear();legacy.clear();details.clear();
        if(panel!=null)panel.stopInlineAudio=()->{};
    }
}
