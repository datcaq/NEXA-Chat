package com.nexa.chat.feature.calling;

import java.util.*;
import java.util.function.Consumer;

public final class IceCandidateQueue {
    public static final class Candidate {
        public final String mid, sdp;
        public final int index;
        public Candidate(String mid, int index, String sdp) {
            if (index < 0 || sdp == null || sdp.trim().isEmpty() || sdp.length() > 8192
                    || mid != null && mid.length() > 256) throw new IllegalArgumentException();
            this.mid = mid;
            this.index = index;
            this.sdp = sdp;
        }
        @Override public boolean equals(Object other) {
            if (!(other instanceof Candidate)) return false;
            Candidate c = (Candidate)other;
            return index == c.index && Objects.equals(mid,c.mid) && sdp.equals(c.sdp);
        }
        @Override public int hashCode() { return Objects.hash(mid,index,sdp); }
    }

    private final Set<Candidate> seen = new HashSet<>();
    private final Queue<Candidate> pending = new ArrayDeque<>();
    private boolean ready;

    void add(Candidate candidate, Consumer<Candidate> deliver) {
        if (seen.contains(candidate)) return;
        if (seen.size() >= 256) throw new IllegalStateException("ICE limit");
        seen.add(candidate);
        if (ready) deliver.accept(candidate);
        else pending.add(candidate);
    }
    void ready(Consumer<Candidate> deliver) {
        ready = true;
        while (!pending.isEmpty()) deliver.accept(pending.remove());
    }
    void clear() {
        seen.clear();
        pending.clear();
        ready = false;
    }
}
