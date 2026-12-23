import java.io.*;
import java.util.*;
import java.security.*;
import java.security.cert.CertificateFactory;
import javax.net.ssl.*;
import org.json.JSONObject;

/** Standalone Android shell transport check. No APK, system CA or trust-all changes. */
public class PremiumProbe {
    static final String HOST = "10.0.2.2";
    static SSLSocketFactory factory;

    static void check(boolean ok) throws IOException {
        if (!ok) throw new IOException("Unexpected staging response");
    }

    static JSONObject http(String path, String token, String json) throws Exception {
        HttpsURLConnection c = (HttpsURLConnection)new java.net.URL("https://"+HOST+":29443/api/v1/"+path).openConnection();
        c.setSSLSocketFactory(factory);
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        if (token!=null) c.setRequestProperty("Authorization","Bearer "+token);
        if (json!=null) {
            c.setRequestProperty("Content-Type","application/json");
            c.setDoOutput(true);
            try (OutputStream o=c.getOutputStream()) { o.write(json.getBytes("UTF-8")); }
        }
        int status=c.getResponseCode();
        System.out.println(path+" "+status);
        if(status==204) return null;
        check(status==200);
        try (BufferedReader in=new BufferedReader(new InputStreamReader(c.getInputStream(),"UTF-8"))) {
            StringBuilder data=new StringBuilder();
            String line;
            while ((line=in.readLine())!=null) data.append(line);
            return new JSONObject(data.toString());
        } finally { c.disconnect(); }
    }

    public static void main(String[] args) throws Exception {
        KeyStore store=KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null,null);
        try(InputStream f=new FileInputStream(args[0])) {
            store.setCertificateEntry("isolated",CertificateFactory.getInstance("X.509").generateCertificate(f));
        }
        TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(store);
        SSLContext ctx=SSLContext.getInstance("TLS");
        ctx.init(null,tm.getTrustManagers(),null);
        factory=ctx.getSocketFactory();
        String creds=new BufferedReader(new InputStreamReader(System.in)).readLine();
        JSONObject login=http("auth/login",null,creds);
        String token=login.getString("accessToken");
        try {
            check(http("capabilities",token,null).getJSONObject("capabilities").getBoolean("inbox.v1"));
            check(http("inbox",token,null).getJSONArray("items").length()>0);
            try (SSLSocket s=(SSLSocket)factory.createSocket(HOST,29443)) {
                s.setSoTimeout(8000);
                SSLParameters params=s.getSSLParameters();
                params.setEndpointIdentificationAlgorithm("HTTPS");
                s.setSSLParameters(params);
                s.startHandshake();
                byte[] nonce=new byte[16];
                new SecureRandom().nextBytes(nonce);
                String key=Base64.getEncoder().encodeToString(nonce);
                String accept=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest(
                    (key+"258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes("US-ASCII")));
                String wire="GET /realtime HTTP/1.1\r\nHost: "+HOST+":29443\r\nConnection: Upgrade\r\nUpgrade: websocket\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: "+key+"\r\nAuthorization: Bearer "+token+"\r\n\r\n";
                s.getOutputStream().write(wire.getBytes("US-ASCII"));
                BufferedReader in=new BufferedReader(new InputStreamReader(s.getInputStream(),"US-ASCII"));
                check(in.readLine().startsWith("HTTP/1.1 101 "));
                boolean valid=false;
                for(String line;(line=in.readLine())!=null&&!line.isEmpty();)
                    if(line.toLowerCase(Locale.ROOT).startsWith("sec-websocket-accept:")) valid=accept.equals(line.split(":",2)[1].trim());
                check(valid);
                System.out.println("WSS 101 verified");
            }
        } finally {
            http("auth/logout",null,new JSONObject().put("refreshToken",login.getString("refreshToken")).toString());
        }
    }
}
