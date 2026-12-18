// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.learning;

/** Process-local invalidation, not an interprocess file lock or a replacement for the restore gate. */
public final class FixedPhraseRevision {
    public static final FixedPhraseRevision APP=new FixedPhraseRevision();
    private long revision;
    private int writers;
    public synchronized long readableRevision() {return writers==0?revision:-1;}
    public synchronized Change beginChange() {writers++;revision++;return new Change(this);}
    public static final class Change implements AutoCloseable {
        private FixedPhraseRevision owner;
        private Change(FixedPhraseRevision owner){this.owner=owner;}
        @Override public void close(){
            FixedPhraseRevision value=owner;
            if(value==null)return;
            synchronized(value){if(owner==null)return;owner=null;value.writers--;value.revision++;}
        }
    }
}
