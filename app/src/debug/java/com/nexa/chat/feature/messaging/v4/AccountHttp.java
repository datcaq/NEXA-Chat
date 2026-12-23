package com.nexa.chat.feature.messaging.v4;

import com.google.gson.JsonObject;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.util.*;
import java.util.function.Supplier;
import okhttp3.*;

/** Isolated only. Anonymous transport must be the bare disposable CA client.
 * Serial worker. Credential arrays are consumed and wiped. */
public final class AccountHttp implements Package2Ports.Account {
    private final HttpUrl origin;
    private final OkHttpClient anonymous,session;
    private final Scope owner;
    private final Supplier<Scope> current;
    private final Runnable retire;
    private boolean retired;

    public AccountHttp(HttpUrl origin,OkHttpClient anonymous,OkHttpClient session,Scope owner,
                       Supplier<Scope> current,Runnable retire){
        if(!origin.isHttps() || !(origin.host().equals("127.0.0.1")||origin.host().equals("10.0.2.2"))
                || origin.port()!=36444&&origin.port()!=36445) throw new IllegalArgumentException();
        this.origin=origin;this.anonymous=safe(anonymous);this.session=safe(session);
        this.owner=Objects.requireNonNull(owner);this.current=current;this.retire=retire;
    }
    static OkHttpClient safe(OkHttpClient source){
        return source.newBuilder().retryOnConnectionFailure(false).followRedirects(false).cache(null).build();
    }
    private void post(boolean authenticated,Scope scope,String path,int status,boolean revoke,Object...args){
        try {
            if(authenticated && (retired||!owner.equals(scope)||!owner.equals(current.get())))
                throw new IllegalStateException("Retired session");
            JsonObject json=new JsonObject();
            char[] proof=null;
            for(int i=0;i<args.length;i+=2){
                String key=(String)args[i];Object value=Objects.requireNonNull(args[i+1]);
                if(key.equals("token")){proof=(char[])value;continue;}
                if(value instanceof Boolean)json.addProperty(key,(Boolean)value);
                else json.addProperty(key,value instanceof char[]?new String((char[])value):value.toString());
            }
            byte[] data=json.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            if(proof!=null){
                for(char ch:proof)if(ch>127||!(Character.isLetterOrDigit(ch)||ch==45||ch==95))
                    throw new IllegalArgumentException("Invalid proof");
                byte[] prefix=",\"token\":\"".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                int pos=data.length-1;
                byte[] full=Arrays.copyOf(data,pos+prefix.length+proof.length+2);
                Arrays.fill(data,(byte)0);data=full;
                System.arraycopy(prefix,0,data,pos,prefix.length);pos+=prefix.length;
                for(char ch:proof)data[pos++]=(byte)ch;
                data[pos++]=34;data[pos]=125;
            }
            var request=new Request.Builder().url(origin.resolve("/api/v1/"+path))
                .post(RequestBody.create(data,MediaType.get("application/json"))).build();
            try(Response response=(authenticated?session:anonymous).newCall(request).execute()){
                if(authenticated&&!owner.equals(current.get()))throw new IllegalStateException("Retired session");
                if(response.code()!=status)throw new RequestTransport.Denied(response.code());
                if(revoke){retired=true;if(owner.equals(current.get()))retire.run();}
            }catch(java.io.IOException error){throw new RequestTransport.Denied(0);}
            finally{Arrays.fill(data,(byte)0);}
        }finally{for(Object arg:args)if(arg instanceof char[])Arrays.fill((char[])arg,'\0');}
    }
    public void requestRecovery(char[] phone){post(false,null,"auth/recovery/request",202,false,"phone",phone);}
    public void reset(char[] token,char[] password){post(false,null,"auth/recovery/reset",204,true,"token",token,"password",password);}
    public void requestPhone(Scope s,char[] phone,char[] password){
        post(true,s,"users/me/phone/request",202,false,"phone",phone,"password",password);
    }
    public void confirmPhone(Scope s,char[] phone,char[] token){
        post(true,s,"users/me/phone/confirm",204,true,"phone",phone,"token",token);
    }
    public void deletionIntent(Scope s,UUID op,char[] password,boolean confirmed){
        if(!confirmed){Arrays.fill(password,'\0');throw new IllegalArgumentException();}
        post(true,s,"users/me/deletion-requests",202,true,"operationId",op,"password",password,"confirmed",true);
    }
    public void cancelDeletion(UUID op,char[] phone,char[] password){
        post(false,null,"auth/deletion/cancel",204,false,"operationId",op,"phone",phone,"password",password);
    }
}
