/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice;
/** Synchronously claims one insertion; stale completion cannot release a newer claim. */
public final class VoiceInsertGuard {
 private long active=0,serial=0;
 public synchronized long begin(){if(active!=0)return 0;active=Math.addExact(serial,1);serial=active;return active;}
 public synchronized void complete(long ticket){if(active==ticket)active=0;}
 public synchronized boolean busy(){return active!=0;}
 public synchronized void cancel(){active=0;}
}
