// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.pinyin;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * One user-facing game resource; contained dictionaries retain distinct native namespaces.
 * The existing verified per-dictionary store remains the only native file writer.
 *
 * Cross-dictionary operations compensate in-process failures but are NOT crash-atomic;
 * on process interruption inspect partial state and retry before claiming full enablement.
 */
public final class UnifiedGamePackManager {
    public static final class Snapshot {
        public final int total, installed, enabled, current;
        public final boolean mixed;
        Snapshot(int total,int installed,int enabled,int current) {
            this.total=total;this.installed=installed;this.enabled=enabled;this.current=current;
            mixed=(installed!=0 && installed!=total) || (enabled!=0 && enabled!=total);
        }
        public boolean ready(){return total>0 && installed==total && current==total;}
        public boolean enabled(){return ready() && enabled==total;}
    }

    private final GamePackStore store;
    private final List<GamePackStore.Definition> definitions;
    private final List<GamePackStore.Definition> priorVersions;

    public UnifiedGamePackManager(GamePackStore store,List<GamePackStore.Definition> definitions) {
        this(store,definitions,java.util.Collections.emptyList());
    }

    public UnifiedGamePackManager(GamePackStore store,List<GamePackStore.Definition> definitions,
                                  List<GamePackStore.Definition> priorVersions) {
        if(store==null||definitions==null||definitions.size()<2||definitions.size()>8)
            throw new IllegalArgumentException("Invalid unified game package");
        Set<String> ids=new HashSet<>();
        for(GamePackStore.Definition d:definitions) {
            if(d==null || !ids.add(d.id)) throw new IllegalArgumentException("Duplicate pack id");
        }
        this.store=store;this.definitions=new ArrayList<>(definitions);
        if(priorVersions==null)throw new IllegalArgumentException("Missing prior version list");
        for(GamePackStore.Definition previous:priorVersions)
            if(previous==null||!ids.contains(previous.id))throw new IllegalArgumentException("Unknown prior pack id");
        this.priorVersions=new ArrayList<>(priorVersions);
    }

    public synchronized Snapshot state() throws IOException {
        int installed=0,enabled=0,current=0;
        for(GamePackStore.Definition d:definitions) {
            GamePackStore.State s=store.state(d);
            if(s.installed) installed++;
            if(s.enabled) enabled++;
            if(s.current) current++;
        }
        return new Snapshot(definitions.size(),installed,enabled,current);
    }

    /** Reads and authenticates every inner resource before touching native dictionaries. */
    public synchronized void install(InputStream bundle,boolean enable) throws IOException {
        if(bundle==null)throw new IOException("Missing unified game bundle");
        Map<String,byte[]> validated=verify(bundle);
        List<GamePackStore.State> old=states();
        Map<String,GamePackStore.Definition> oldDefinitions=new HashMap<>();
        Map<String,byte[]> rollbackBytes=new HashMap<>();
        for(int i=0;i<old.size();i++) {
            if(old.get(i).installed && !old.get(i).current) {
                GamePackStore.Definition next=definitions.get(i);
                for(GamePackStore.Definition previous:priorVersions) {
                    if(previous.id.equals(next.id) && store.state(previous).current) {
                        rollbackBytes.put(next.id,store.readCurrent(previous));
                        oldDefinitions.put(next.id,previous);
                        break;
                    }
                }
                if(!oldDefinitions.containsKey(next.id))
                    throw new IOException("已安装游戏词库不是已知旧版，原文件已保留，请先检查词库管理");
            }
        }
        int attempted=0;
        try {
            for(int i=0;i<definitions.size();i++) {
                GamePackStore.Definition d=definitions.get(i);
                GamePackStore.State prior=old.get(i);
                attempted=i+1;
                if(prior.installed && prior.current) {
                    if(prior.enabled!=enable)store.setEnabled(d,enable);
                } else store.install(d,new ByteArrayInputStream(validated.get(d.id)),enable);
            }
        } catch(IOException|RuntimeException error) {
            IOException outcome=new IOException("Unified installation failed; attempting to restore previous state",error);
            // Reverse order: preserve every previously present resource; do not delete unknown files.
            for(int i=attempted-1;i>=0;i--) {
                try {
                    GamePackStore.Definition d=definitions.get(i);
                    GamePackStore.State previous=old.get(i);
                    GamePackStore.State now=store.state(d);
                    if(oldDefinitions.containsKey(d.id))
                        store.install(oldDefinitions.get(d.id),new ByteArrayInputStream(rollbackBytes.get(d.id)),previous.enabled);
                    else if(!previous.installed && now.installed)store.remove(d);
                    else if(previous.installed && now.installed && now.enabled!=previous.enabled)
                        store.setEnabled(d,previous.enabled);
                } catch(IOException|RuntimeException rollbackFailure) {outcome.addSuppressed(rollbackFailure);}
            }
            throw outcome;
        }
    }

    public synchronized void setEnabled(boolean enabled) throws IOException {
        List<GamePackStore.State> before=states();
        for(GamePackStore.State s:before)
            if(!s.installed || !s.current)throw new IOException("Unified resource is incomplete; reinstall from bundle first");
        int attempted=0;
        try {
            for(int i=0;i<definitions.size();i++){
                attempted=i+1;
                if(before.get(i).enabled!=enabled)store.setEnabled(definitions.get(i),enabled);
            }
        }catch(IOException|RuntimeException error){
            IOException outcome=new IOException("Unable to switch all game dictionaries; restoring previous flags",error);
            for(int i=attempted-1;i>=0;i--)try{
                GamePackStore.State now=store.state(definitions.get(i));
                if(now.installed && now.enabled!=before.get(i).enabled)
                    store.setEnabled(definitions.get(i),before.get(i).enabled);
            }catch(IOException|RuntimeException rollbackFailure){outcome.addSuppressed(rollbackFailure);}
            throw outcome;
        }
    }

    /** Removal is idempotent but crash-interrupted removal may need another pass. */
    public synchronized void removeInstalledCopies() throws IOException {
        // Validate all components first, so detectable corruption cannot cause partial deletion.
        List<GamePackStore.State> existing=states();
        for(int i=0;i<definitions.size();i++)
            if(existing.get(i).installed)store.remove(definitions.get(i));
    }

    private List<GamePackStore.State> states() throws IOException {
        List<GamePackStore.State> list=new ArrayList<>();
        for(GamePackStore.Definition d:definitions)list.add(store.state(d));
        return list;
    }

    private Map<String,byte[]> verify(InputStream bundle) throws IOException {
        Map<String,GamePackStore.Definition> expected=new HashMap<>();
        for(GamePackStore.Definition d:definitions)expected.put(d.id+".dict",d);
        Map<String,byte[]> data=new HashMap<>();
        Set<String> seenMetadata=new HashSet<>();
        try(ZipInputStream zip=new ZipInputStream(bundle)){
            ZipEntry e;
            while((e=zip.getNextEntry())!=null){
                String name=e.getName();
                if(java.util.Arrays.asList("README.md","SOURCES.md","LICENSE-ROCO-CC-BY-SA-4.0.txt",
                        "LICENSE-PNS-CC0.txt","LICENSE-PNS.txt","source/entries.tsv","source/sources.json","manifest.json").contains(name)) {
                    if(!seenMetadata.add(name))throw new IOException("Duplicate game archive metadata");
                    byte[] skip=new byte[8192];int read;long count=0;
                    while((read=zip.read(skip))!=-1) {
                        count+=read;
                        if(count>4L*1024*1024)throw new IOException("Game metadata exceeds supported size");
                    }
                    zip.closeEntry();continue;
                }
                GamePackStore.Definition d=expected.get(name);
                if(e.isDirectory()||d==null||data.containsKey(d.id))
                    throw new IOException("Unknown or duplicate entry in unified game archive");
                if(e.getSize()>d.bytes)throw new IOException("Untrusted archive entry size");
                ByteArrayOutputStream output=new ByteArrayOutputStream((int)d.bytes);
                byte[] buffer=new byte[8192];long count=0;int n;
                while((n=zip.read(buffer))!=-1){
                    if(n==0)continue;
                    count+=n;
                    if(count>d.bytes)throw new IOException("Archive exceeds exact declared size");
                    output.write(buffer,0,n);
                }
                zip.closeEntry();
                byte[] bytes=output.toByteArray();
                if(count!=d.bytes || !sha256(bytes).equals(d.sha256))
                    throw new IOException("Game archive SHA-256 does not match signed manifest");
                data.put(d.id,bytes);
            }
        }
        if(data.size()!=definitions.size())
            throw new IOException("Unified archive lacks a required native dictionary");
        return data;
    }

    private static String sha256(byte[] bytes)throws IOException{
        try {
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder output=new StringBuilder(64);
            for(byte b:digest)output.append(Character.forDigit((b>>>4)&15,16)).append(Character.forDigit(b&15,16));
            return output.toString();
        }catch(NoSuchAlgorithmException error){throw new IOException(error);}
    }
}
