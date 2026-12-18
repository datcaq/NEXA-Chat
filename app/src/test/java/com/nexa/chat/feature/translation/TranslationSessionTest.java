package com.nexa.chat.feature.translation;

import org.junit.Test;
import java.util.*;
import java.util.function.*;
import static com.nexa.chat.feature.translation.TranslationSession.Direction.*;
import static org.junit.Assert.*;

public class TranslationSessionTest implements TranslationSession.Engine {
    final UUID id = UUID.randomUUID();
    boolean current = true, visible = true;
    int calls, closed, renders;
    Consumer<String> reply;
    Supplier<String> source;
    final TranslationSession session = new TranslationSession(this,() -> current,key -> visible && key.equals(id));

    public void translate(TranslationSession.Direction direction,Supplier<String> body,Consumer<String> done) {
        source = body;
        reply = done;
        calls++;
    }
    public void close() { closed++; }
    private void request() { session.request(id,"hello",EN_TO_VI,ok -> renders++); }

    @Test public void sourceRemainsOriginalAndCacheIsAdmissionLocal() {
        request();
        request();
        assertEquals("hello",source.get());
        reply.accept("xin chào");
        assertEquals("xin chào",session.result(id,"hello"));
        assertNull(session.result(id,"edited"));
        assertNull(session.result(id,"hello"));
        request();
        assertEquals(2,calls);
        current = false;
        assertNull(source.get());
        reply.accept("late");
        assertEquals(1,closed);
        assertEquals(1,renders);
        current = true;
        assertNull(session.result(id,"hello"));
    }

    @Test public void directionChangeResetAndRevocationFenceOldCallbacks() {
        request();
        var stale = reply;
        session.request(id,"hello",VI_TO_EN,ok -> renders++);
        stale.accept("late");
        assertEquals(0,renders);
        session.clear();
        reply.accept("late");
        assertNull(source.get());
        request();
        visible = false;
        reply.accept("late");
        visible = true;
        assertNull(session.result(id,"hello"));
        assertEquals(0,renders);
        session.close();
        session.close();
        assertEquals(1,closed);
    }

    @Test public void unavailableModelAllowsExplicitRetry() {
        request();
        reply.accept(null);
        assertNull(session.result(id,"hello"));
        request();
        reply.accept("translated");
        request();
        assertEquals(2,calls);
        assertEquals("translated",session.result(id,"hello"));
    }
}
