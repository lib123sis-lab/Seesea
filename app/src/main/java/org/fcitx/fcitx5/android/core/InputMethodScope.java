// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;

/** Product input modes; translation languages and handwriting tools are separate. */
public final class InputMethodScope {
    private InputMethodScope() {}

    public static boolean isSupported(String name) {
        return "pinyin".equals(name) || "shuangpin".equals(name) || "keyboard-us".equals(name);
    }

    public static List<String> enabled(Collection<String> configured, Collection<String> available) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String name : configured) if (isSupported(name) && available.contains(name)) result.add(name);
        if (result.isEmpty()) {
            if (available.contains("pinyin")) result.add("pinyin");
            else if (available.contains("keyboard-us")) result.add("keyboard-us");
            else throw new IllegalStateException("拼音和英语引擎均不可用，已保留原输入方式配置");
        }
        return new ArrayList<>(result);
    }

    /**
     * Product default: Pinyin above the English layout. Only the untouched engine order
     * (English first) is rewritten; an order the user dragged into is kept verbatim.
     */
    public static List<String> withProductDefaultOrder(Collection<String> names) {
        List<String> ordered = new ArrayList<>(names);
        if (ordered.equals(Arrays.asList("keyboard-us", "pinyin"))) {
            return new ArrayList<>(Arrays.asList("pinyin", "keyboard-us"));
        }
        return ordered;
    }
}
