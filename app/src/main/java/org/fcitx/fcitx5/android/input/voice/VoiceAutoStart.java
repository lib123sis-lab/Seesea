/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice;
/** One explicit entry authorizes only one capture after model preparation. */
public final class VoiceAutoStart {
 private long session=-1; private Object editor; private boolean pending;
 public void request(long session,Object editor){this.session=session;this.editor=editor;pending=editor!=null;}
 public boolean consume(long session,Object editor){
  if(!pending || editor==null || this.session!=session || this.editor!=editor)return false;
  cancel();return true;
 }
 public void cancel(){pending=false;editor=null;session=-1;}
}
