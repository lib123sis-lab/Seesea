// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.pinyin;

import java.util.*;
import java.util.concurrent.CancellationException;

/** Sequential per-pack transactions; a failed pack does not hide successful work. */
public final class DictionaryBulkOperations {
    public interface Resource { String name(); void perform(String action) throws Exception; }
    public interface Check { void run() throws Exception; }
    public interface Progress { void next(String name); }
    public static final class Result {
        public int completed;
        public boolean cancelled;
        public final List<String> failures = new ArrayList<>();
    }
    private DictionaryBulkOperations() {}
    public static Result run(List<Resource> resources,String action,Check cancel,Progress progress,Check reload) {
        if(!Arrays.asList("download","refresh","enable","disable","remove").contains(action))throw new IllegalArgumentException("Unknown dictionary operation");
        Result result=new Result();
        try {
            for(Resource resource:resources) {
                cancel.run();progress.next(resource.name());
                try { resource.perform(action);result.completed++; }
                catch(CancellationException error){throw error;}
                catch(Exception error){result.failures.add(resource.name()+"："+error.getLocalizedMessage());}
            }
        } catch(CancellationException error){result.cancelled=true;}
        catch(Exception error){result.failures.add(error.getLocalizedMessage());}
        finally {
            // Even an interrupted batch may have committed a pack before cancellation.
            try { reload.run(); } catch(Exception error){result.failures.add("重载词库："+error.getLocalizedMessage());}
        }
        return result;
    }
}
