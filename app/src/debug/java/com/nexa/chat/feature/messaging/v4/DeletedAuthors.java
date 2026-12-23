package com.nexa.chat.feature.messaging.v4;

import java.util.*;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import okhttp3.*;

/** Attach only to canonical history. No global deleted-author cache. */
public final class DeletedAuthors {
    private final ChatAdmission scope;
    private final Object page;
    private final Set<UUID> marked=new HashSet<>();
    public static Request.Builder optIn(Request.Builder history){
        return history.header("X-Deleted-Author-Projection","1");
    }
    public DeletedAuthors(ChatAdmission scope,Object page,Set<UUID> authorized,Headers headers){
        this.scope=Objects.requireNonNull(scope);this.page=Objects.requireNonNull(page);
        var lines=headers.values("X-Deleted-Author-Messages");
        if(lines.isEmpty())return;
        if(lines.size()!=1)throw new IllegalArgumentException();
        if(lines.get(0).isEmpty())return;
        for(String text:lines.get(0).split(",",-1)){
            UUID id=UUID.fromString(text);
            if(!text.equals(id.toString())||!authorized.contains(id)||!marked.add(id))throw new IllegalArgumentException();
        }
    }
    public boolean marked(ChatAdmission current,Object ticket,UUID message){
        return scope==current&&page==ticket&&marked.contains(message);
    }
}
