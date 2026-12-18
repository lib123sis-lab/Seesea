/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.theme;

import java.util.LinkedHashMap;
import java.util.Map;

/** Ephemeral semantic state. The coordinator never receives editor or clipboard contents. */
public final class CharacterCoordinator {
    public enum Source { INPUT, CLIPBOARD, TOOL }
    public enum Feedback { WAVE, BLINK, TYPE, WRITE, HEADPHONES }
    private static final long FEEDBACK_MS = 650;
    private static final long TYPING_IDLE_MS = 1800;
    private static final class Owner {
        final Source source;
        CharacterScenePolicy.Activity activity = CharacterScenePolicy.Activity.NONE;
        long typingUntil;
        Owner(Source source) { this.source = source; }
    }
    private final Map<Long, Owner> owners = new LinkedHashMap<>();
    private long nextToken;
    private long feedbackOwner;
    private long feedbackUntil;
    private boolean feedbackDirect;
    private Feedback currentFeedback;

    public long open(Source source) {
        if (source == null) throw new IllegalArgumentException("source required");
        long token = ++nextToken;
        owners.put(token, new Owner(source));
        return token;
    }
    public boolean close(long token) {
        if (owners.remove(token) == null) return false;
        if (feedbackOwner == token) { currentFeedback = null; feedbackUntil = 0; feedbackOwner = 0; }
        return true;
    }
    public boolean setActivity(long token, CharacterScenePolicy.Activity activity) {
        Owner owner = owners.get(token);
        if (owner == null || activity == null) return false;
        owner.activity = activity;
        return true;
    }
    /** Only live input owners may extend typing; no typed content is retained. */
    public boolean markTyping(long token, long now) {
        Owner owner = owners.get(token);
        if (owner == null || owner.source != Source.INPUT || now < 0) return false;
        owner.activity = CharacterScenePolicy.Activity.TYPING;
        owner.typingUntil = now + TYPING_IDLE_MS;
        return true;
    }
    public long typingRemaining(long token, long now) {
        Owner owner = owners.get(token);
        if (owner == null || owner.activity != CharacterScenePolicy.Activity.TYPING || now < 0) return 0;
        return Math.max(0, owner.typingUntil - now);
    }
    public boolean expireTyping(long token, long now) {
        Owner owner = owners.get(token);
        if (owner == null || owner.source != Source.INPUT || now < 0 ||
            owner.activity != CharacterScenePolicy.Activity.TYPING || now < owner.typingUntil) return false;
        owner.activity = CharacterScenePolicy.Activity.NONE;
        owner.typingUntil = 0;
        return true;
    }
    public CharacterScenePolicy.Activity activity() {
        CharacterScenePolicy.Activity result = CharacterScenePolicy.Activity.NONE;
        for (Owner owner : owners.values()) if (owner.activity != CharacterScenePolicy.Activity.NONE) result = owner.activity;
        return result;
    }
    public boolean feedback(long token, Feedback feedback, boolean direct, long now) {
        if (!owners.containsKey(token) || feedback == null || now < 0) return false;
        if (currentFeedback != null && now < feedbackUntil && feedbackDirect && !direct) return false;
        feedbackOwner = token;
        currentFeedback = feedback;
        feedbackDirect = direct;
        feedbackUntil = now + FEEDBACK_MS;
        return true;
    }
    public Feedback feedbackAt(long now) {
        return currentFeedback != null && now < feedbackUntil && owners.containsKey(feedbackOwner) ? currentFeedback : null;
    }
    public boolean ownsFeedback(long token, long now) {
        return token == feedbackOwner && feedbackAt(now) != null;
    }
}
