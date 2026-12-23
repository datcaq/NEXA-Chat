package com.nexa.chat.feature.messaging.realtime;

import android.app.*;
import android.content.*;
import android.os.*;
import androidx.core.app.NotificationCompat;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxRestController;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.util.*;
import java.util.function.BooleanSupplier;

/** One owner per authenticated socket. No message bodies, grants or account IDs in intents. */
public final class SessionAlerts implements AutoCloseable {
    static final String MESSAGES="nexa.messages", CALLS="nexa.incoming";
    private static final String PREFIX="nexa.alert.";
    private final Context app;
    private final NotificationManager manager;
    private final BooleanSupplier live;
    private final PremiumInboxRestController inbox;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Map<UUID,Summary> previous=new HashMap<>();
    private final Map<UUID,String> routes=new HashMap<>();
    private boolean closed, seeded, fetching, trailing;
    private boolean queued;
    private final Runnable query=()->{queued=false;refresh();};
    private UUID ringing;
    private UUID activeRoom;
    void room(UUID id){
        activeRoom=id;
        // A room only suppresses its own notification, never the account snapshot.
        if(id!=null) cancel(id);
        else if(foreground && !closed) changed();
    }
    static boolean notifyRoom(UUID active, UUID incoming, boolean foreground) {
        return !foreground || !incoming.equals(active);
    }
    private long firstHint=-1;
    void hint(){
        if(com.nexa.chat.BuildConfig.DEBUG && firstHint<0)firstHint=SystemClock.elapsedRealtime();
        changed();
    }
    private Runnable refreshView;
    private boolean foreground;
    private final Runnable check=this::refresh;
    void foreground(boolean value) {
        foreground=value;
        main.removeCallbacks(check);
        // The current backend only advertises room-scoped summaries. One final
        // reconciliation on stop; Android may suspend this process at any time.
        if(!closed)main.postDelayed(check,value?10000:12000);
    }

    void observe(Runnable callback){refreshView=callback;}
    public static void setup(Context context) {
        var m=context.getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel(MESSAGES,context.getString(R.string.home_messages),
                NotificationManager.IMPORTANCE_DEFAULT));
        m.createNotificationChannel(new NotificationChannel(CALLS,context.getString(R.string.v4_incoming),
                NotificationManager.IMPORTANCE_HIGH));
        // Process recreation cannot restore an old session's in-memory routing capability.
        for(var item:m.getActiveNotifications())
            if(item.getTag()!=null && item.getTag().startsWith(PREFIX))m.cancel(item.getTag(),item.getId());
    }
    public static String status(Context c) {
        var m=c.getSystemService(NotificationManager.class);
        return c.getString(R.string.alert_state,
                c.getString(enabled(m,MESSAGES)?R.string.alert_on:R.string.alert_off),
                c.getString(enabled(m,CALLS)?R.string.alert_on:R.string.alert_off));
    }
    static boolean enabled(NotificationManager m,String channel) {
        var ch=m.getNotificationChannel(channel);
        return m.areNotificationsEnabled() && ch!=null && ch.getImportance()!=NotificationManager.IMPORTANCE_NONE;
    }
    SessionAlerts(Context c,Scope scope,okhttp3.Call.Factory client,okhttp3.HttpUrl origin,BooleanSupplier live) {
        app=c.getApplicationContext();
        manager=app.getSystemService(NotificationManager.class);
        this.live=live;
        inbox=new PremiumInboxRestController(client,origin,scope,
                ()->live.getAsBoolean()?scope:null,this::result);
        inbox.useExternalPreferences();
    }
    void changed(){
        if(closed)return;
        if (fetching) { trailing=true; return; }
        main.removeCallbacks(check);
        // Bound the burst window even if messages keep arriving.
        if (!queued) {
            queued=true;
            main.postDelayed(query,300);
        }
    }
    private void refresh(){
        if(!closed&&live.getAsBoolean()){
            if (fetching) { trailing=true; return; }
            fetching=true;
            inbox.refresh(Filter.ALL,false);
            if(foreground && activeRoom==null){
                main.removeCallbacks(check);
                main.postDelayed(check,10000);
            }
        }
    }
    static UUID grant(Summary s){return s.type()==Type.GROUP?s.membershipPeriod():s.directAuthorityId();}
    static boolean newer(Summary before,Summary now){
        if(before==null||!before.conversationId().equals(now.conversationId())
                ||!before.visibilityRevision().equals(now.visibilityRevision())
                ||before.type()!=now.type()||!grant(before).equals(grant(now)))return false;
        var p=now.lastVisibleMessage();
        var old=before.lastVisibleMessage();
        // A fresh server preview is evidence of arrival, even without an unread projection.
        // Never synthesize a count or override a known read cursor.
        return p!=null&&!p.own()&&(now.unreadCount()==null||now.unreadCount()>0)
                &&(now.readThrough()==null||new java.math.BigInteger(p.sequence())
                        .compareTo(new java.math.BigInteger(now.readThrough()))>0)
                &&(old==null||(!old.messageId().equals(p.messageId())
                &&new java.math.BigInteger(p.sequence()).compareTo(new java.math.BigInteger(old.sequence()))>0));
    }
    private void result(PremiumInboxRestController.Event e){
        if(closed)return;
        if (e==PremiumInboxRestController.Event.READY || e==PremiumInboxRestController.Event.FAILED
                || e==PremiumInboxRestController.Event.UNSUPPORTED) {
            fetching=false;
            if (trailing) { trailing=false; changed(); }
        }
        if(!live.getAsBoolean()||e==PremiumInboxRestController.Event.FAILED
                ||e==PremiumInboxRestController.Event.UNSUPPORTED){firstHint=-1;clearMessages();return;}
        if(e!=PremiumInboxRestController.Event.READY)return;
        var next=new HashMap<UUID,Summary>();
        for(var row:inbox.projection().rows(Filter.ALL)){
            var id=row.conversationId();
            var old=previous.get(id);
            next.put(id,row);
            if(old==null||!grant(old).equals(grant(row))||Integer.valueOf(0).equals(row.unreadCount())
                    ||!notifyRoom(activeRoom,id,foreground)||!old.visibilityRevision().equals(row.visibilityRevision())
                    ||(row.readThrough()!=null && row.lastVisibleMessage()!=null
                        && new java.math.BigInteger(row.readThrough()).compareTo(
                                new java.math.BigInteger(row.lastVisibleMessage().sequence()))>=0)
                    ||row.lastVisibleMessage()==null||row.lastVisibleMessage().own())cancel(id);
            if(com.nexa.chat.BuildConfig.DEBUG && old!=null && row.lastVisibleMessage()!=null
                    && (old.lastVisibleMessage()==null || !old.lastVisibleMessage().messageId().equals(row.lastVisibleMessage().messageId())))
                android.util.Log.d("NexaAlerts","preview changed, own="+row.lastVisibleMessage().own()
                        +" unread="+(row.unreadCount()==null?"unknown":row.unreadCount()>0?"positive":"zero")
                        +" eligible="+newer(old,row)+" enabled="+enabled(manager,MESSAGES));
            if(seeded&&notifyRoom(activeRoom,id,foreground)&&newer(old,row)){
                String key=UUID.randomUUID().toString();
                routes.put(id,key);
                // No authenticated lock-screen preview preference is exposed by the current contract.
                show(id,MESSAGES,key,R.string.alert_new,300000);
            }
        }
        boolean changed=!next.keySet().equals(previous.keySet());
        for(var entry:next.entrySet()){
            var a=previous.get(entry.getKey());
            var b=entry.getValue();
            if(a==null||!a.revision().equals(b.revision())||!grant(a).equals(grant(b))
                    ||!Objects.equals(a.unreadCount(),b.unreadCount())
                    ||!a.visibilityRevision().equals(b.visibilityRevision())
                    ||!Objects.equals(a.title(),b.title())||!Objects.equals(a.avatarRef(),b.avatarRef())
                    ||!Objects.equals(a.lastVisibleMessage()==null?null:a.lastVisibleMessage().messageId(),
                            b.lastVisibleMessage()==null?null:b.lastVisibleMessage().messageId()))changed=true;
        }
        // An interrupted room fetch can leave the list older than our initial snapshot.
        if(com.nexa.chat.BuildConfig.DEBUG && firstHint>=0 && !trailing && !queued){
            android.util.Log.d("NexaAlerts","hint_to_snapshot_ms="+(SystemClock.elapsedRealtime()-firstHint));
            firstHint=-1;
        }
        if(changed&&foreground&&refreshView!=null)refreshView.run();
        for(UUID id:previous.keySet())if(!next.containsKey(id))cancel(id);
        previous.clear();previous.putAll(next);seeded=true;
    }
    void incoming(UUID id,long ttl){
        if(ttl<=0||id.equals(ringing))return;
        stopCall();
        ringing=id;
        show(id,CALLS,UUID.randomUUID().toString(),R.string.v4_incoming,ttl);
    }
    void stopCall(){
        if(ringing!=null)manager.cancel(PREFIX+ringing,2);
        ringing=null;
    }
    private void show(UUID id,String channel,String key,int label,long ttl){
        if(closed||!live.getAsBoolean()||!enabled(manager,channel))return;
        boolean call=CALLS.equals(channel);
        Intent target=new Intent(app,MainActivity.class).setAction(PREFIX+key)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent tap=PendingIntent.getActivity(app,0,target,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_ONE_SHOT);
        var notification=new NotificationCompat.Builder(app,channel)
                .setSmallIcon(call?R.drawable.nx_call_voice:R.drawable.ic_home_messages)
                .setContentTitle(app.getString(R.string.app_name)).setContentText(app.getString(label))
                .setVisibility(NotificationCompat.VISIBILITY_SECRET).setAutoCancel(true)
                .setCategory(call?NotificationCompat.CATEGORY_CALL:NotificationCompat.CATEGORY_MESSAGE)
                .setContentIntent(tap).setTimeoutAfter(ttl).setOnlyAlertOnce(true).build();
        try{manager.notify(PREFIX+id,call?2:1,notification);
            if(!call && com.nexa.chat.BuildConfig.DEBUG && firstHint>=0)
                android.util.Log.d("NexaAlerts","hint_to_notify_ms="+(SystemClock.elapsedRealtime()-firstHint));
        }catch(SecurityException denied){ /* permission revoked */ }
    }
    Summary consume(String action){
        if(closed||!live.getAsBoolean()||action==null)return null;
        for(var entry:new HashMap<>(routes).entrySet())if(action.equals(PREFIX+entry.getValue())){
            cancel(entry.getKey());return previous.get(entry.getKey());
        }
        return null;
    }
    private void cancel(UUID id){if(routes.remove(id)!=null)manager.cancel(PREFIX+id,1);}
    private void clearMessages(){
        for(UUID id:new HashSet<>(routes.keySet()))cancel(id);
        previous.clear();seeded=false;
    }
    @Override public void close(){
        closed=true;refreshView=null;main.removeCallbacks(check);main.removeCallbacks(query);inbox.close();clearMessages();stopCall();
    }
}
