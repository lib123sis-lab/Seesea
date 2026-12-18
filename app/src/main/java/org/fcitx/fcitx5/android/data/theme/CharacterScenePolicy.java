// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme;

/** Semantic events only. No editor content, network, Android or background clock. */
public final class CharacterScenePolicy {
    public enum Mode { AUTO, SLEEP, WORK, PLAY, REST }
    public enum Activity { NONE, TYPING, HANDWRITING, LISTENING, TRANSLATING }
    public enum Scene { SLEEP, WORK, PLAY, REST, WRITING, LISTENING, TRANSLATING }
    public static final class Schedule {
        public static final Schedule DEFAULT=new Schedule(1380,420);
        private final int[] edges;
        public Schedule(int... edges) {
            if(edges.length!=2)throw new IllegalArgumentException("Sleep start/end required");
            this.edges=edges.clone();
            for(int minute:edges)if(minute<0 || minute>=1440)throw new IllegalArgumentException("Invalid local minute");
        }
        public int edge(int index){return edges[index];}
        private boolean contains(int band,int minute) {
            int start=edges[band*2],end=edges[band*2+1];
            if(start==end)return false; // Equal endpoints disable that time band.
            return start<end ? minute>=start && minute<end : minute>=start || minute<end;
        }
    }
    private CharacterScenePolicy(){}
    public static Mode mode(String stored) {
        try{return Mode.valueOf(stored);}catch(IllegalArgumentException|NullPointerException ignored){return Mode.AUTO;}
    }
    public static Scene resolve(Mode mode,int localMinute,Activity activity,Schedule schedule) {
        if(localMinute<0 || localMinute>=1440)throw new IllegalArgumentException("Invalid local minute");
        // A sleeping character only wakes briefly on explicit interaction.
        // Keyboard activity must not override the shared sleep schedule.
        if(mode==Mode.SLEEP || mode==Mode.AUTO && schedule.contains(0,localMinute))return Scene.SLEEP;
        switch(activity) {
            case TYPING:return Scene.WORK;
            case HANDWRITING:return Scene.WRITING;
            case LISTENING:return Scene.LISTENING;
            case TRANSLATING:return Scene.TRANSLATING;
            default:break;
        }
        switch(mode) {
            case SLEEP:return Scene.SLEEP;
            case WORK:return Scene.WORK;
            case PLAY:return Scene.PLAY;
            case REST:return Scene.REST;
            default:
                if(schedule.contains(0,localMinute))return Scene.SLEEP;
                return Scene.PLAY;
        }
    }
    public static long nextMinuteDelay(long wallMillis){
        long remainder=wallMillis%60_000;
        if(remainder<0)remainder+=60_000;
        return 60_000-remainder;
    }
}
