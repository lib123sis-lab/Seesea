// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;
import java.util.*;
/** Confirmed-for-continuation segments stay local until explicit candidate/insert action. */
public final class HandwritingDraft {
 private final List<String> segments=new ArrayList<>();
 public String text(){return String.join("",segments);}
 public String with(String segment){String joined=text()+segment;if(joined.codePointCount(0,joined.length())>512)throw new IllegalArgumentException("Draft too long");return joined;}
 public void stage(String segment){if(segment==null||segment.isEmpty())throw new IllegalArgumentException("Empty segment");with(segment);segments.add(segment);}
 public List<String> snapshot(){return new ArrayList<>(segments);}
 public void undo(){if(!segments.isEmpty())segments.remove(segments.size()-1);}
 public void clear(){segments.clear();}
}
