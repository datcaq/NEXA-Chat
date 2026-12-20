package com.nexa.chat.feature.messaging.advanced;

import com.google.gson.JsonObject;
import java.util.*;
import okhttp3.*;

/** Common wire format for foreground and executable serving checks. No socket or credentials. */
public final class ServingReactionWire {
    private ServingReactionWire() {}
    public static final List<String> EMOJI = Collections.unmodifiableList(
            Arrays.asList("👍","❤️","😆","😮","😢","😡"));

    public static Request request(HttpUrl origin, ChatAdmission scope, UUID message,
                                  UUID operation, String revision, String emoji) {
        if (!origin.isHttps()) throw new IllegalArgumentException();
        boolean group = scope.type == com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type.GROUP;
        String path="/api/v1/"+(group?"groups/":"conversations/")+scope.conversation+"/messages/"+message+"/reactions";
        var builder=new Request.Builder().url(origin.resolve(path))
                .header(group?"X-Membership-Period":"X-Direct-Authority",scope.lineage.toString())
                .header("X-Visibility-Revision",Long.toString(scope.visibility));
        if(operation!=null){
            if(!revision.matches("0|[1-9][0-9]{0,18}") || (emoji!=null && !EMOJI.contains(emoji)))
                throw new IllegalArgumentException();
            var body=new JsonObject();
            body.addProperty("operationId",operation.toString());
            body.addProperty("expectedRevision",revision);
            body.addProperty("emoji",emoji);
            builder.put(RequestBody.create(body.toString(),MediaType.get("application/json")));
        }
        return builder.header("Cache-Control","no-store").build();
    }

    public static ReactionRepository.Aggregate decode(ReactionRepository repository, boolean group,
                                                       UUID message, JsonObject dto) {
        if(dto.size()!=5 || !message.toString().equals(string(dto,"messageId"))
                || !(group?"SELF_ONLY":"DIRECT_VISIBLE").equals(string(dto,"scope")))
            throw new IllegalArgumentException();
        String mine=dto.get("mine").isJsonNull()?null:string(dto,"mine");
        var counts=new HashMap<String,String>();
        var raw=dto.getAsJsonObject("counts");
        for(String key:raw.keySet()) counts.put(key,string(raw,key));
        if(group && !(mine==null?counts.isEmpty():counts.equals(Collections.singletonMap(mine,"1"))))
            throw new IllegalArgumentException();
        return repository.decode(message,string(dto,"revision"),counts,mine);
    }

    private static String string(JsonObject j,String name){
        if(!j.getAsJsonPrimitive(name).isString()) throw new IllegalArgumentException();
        return j.get(name).getAsString();
    }

}
