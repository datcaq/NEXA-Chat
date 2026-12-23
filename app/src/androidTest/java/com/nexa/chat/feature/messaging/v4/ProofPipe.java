package com.nexa.chat.feature.messaging.v4;

import android.content.*;
import android.os.SystemClock;
import android.system.*;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.gson.JsonObject;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static android.system.OsConstants.*;

/** Only the TV3 disposable proof_runner writes this FIFO. Broadcast carries no data. */
public final class ProofPipe {
    public interface Use {void consume(char[] proof)throws Exception;}
    public static void read(Scope owner,boolean phone,Runnable request,Use use)throws Exception{
        Context ctx=InstrumentationRegistry.getInstrumentation().getTargetContext();
        String purpose=phone?"PHONE":"RESET";
        String path=new File(ctx.getFilesDir(),"tv3-"+purpose).getPath();
        String action=ctx.getPackageName()+".ARMED_"+purpose;
        CountDownLatch armed=new CountDownLatch(1);
        BroadcastReceiver receiver=new BroadcastReceiver(){
            public void onReceive(Context context,Intent intent){if(action.equals(intent.getAction()))armed.countDown();}
        };
        byte[] bytes=new byte[44];
        char[] proof=new char[43];
        FileDescriptor fd=null;
        boolean fifo=false,metadata=false;
        ctx.registerReceiver(receiver,new IntentFilter(action),"android.permission.DUMP",null,Context.RECEIVER_EXPORTED);
        try{
            Os.mkfifo(path,0600);fifo=true;
            fd=Os.open(path,O_RDONLY|O_NONBLOCK|O_NOFOLLOW,0);
            if((Os.fstat(fd).st_mode&0777)!=0600)throw new IOException("FIFO mode");
            JsonObject o=new JsonObject();
            o.addProperty("actor",owner.account().toString());
            o.addProperty("purpose",purpose);
            if(phone)o.addProperty("sessionId",owner.sessionId().toString());
            var meta=Os.open(path+".json",O_WRONLY|O_CREAT|O_EXCL|O_NOFOLLOW,0600);metadata=true;
            try{
                byte[] json=o.toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                if(Os.write(meta,json,0,json.length)!=json.length)throw new IOException("metadata");
            }finally{Os.close(meta);}
            android.util.Log.i("TV3Fixture","Waiting "+purpose);
            if(!armed.await(45,TimeUnit.SECONDS))throw new IOException("Missing ARMED");
            request.run();
            long end=SystemClock.elapsedRealtime()+90000;
            int n=0;
            while(SystemClock.elapsedRealtime()<end){
                int count=-1;
                try{count=Os.read(fd,bytes,n,bytes.length-n);}
                catch(ErrnoException e){if(e.errno!=EAGAIN)throw e;}
                if(count==0&&n>0){
                    if(n!=43)throw new IOException("Truncated");
                    for(int i=0;i<n;i++){
                        int c=bytes[i];
                        if(!(c>=65&&c<=90||c>=97&&c<=122||c>=48&&c<=57||c==45||c==95))
                            throw new IOException("Encoding");
                        proof[i]=(char)c;
                    }
                    Arrays.fill(bytes,(byte)0);
                    use.consume(proof);return;
                }
                if(count>0){n+=count;if(n>43)throw new IOException("Oversize");}
                else Thread.sleep(15);
            }
            throw new IOException("FIFO timeout");
        }finally{
            Arrays.fill(bytes,(byte)0);Arrays.fill(proof,'\0');
            ctx.unregisterReceiver(receiver);
            try{if(fd!=null)Os.close(fd);}
            finally{try{if(metadata)Os.remove(path+".json");}finally{if(fifo)Os.remove(path);}}
        }
    }
}
