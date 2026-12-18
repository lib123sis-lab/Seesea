// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.learning;

import java.nio.charset.StandardCharsets;
import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/**
 * Bounded C2 evidence, durable personal relations and reversible short-term statistics.
 * Does not mutate native history, fixed phrases, candidates, editor text or disk.
 * This is intentionally not a ranking adapter: native candidate identity is required first.
 * All time inputs are monotonic elapsed milliseconds, never wall-clock timestamps.
 */
public final class CorrectionLearning {
    private static final long WINDOW = 6000, PAIR_WINDOW = 30 * 60_000L, DAY = 86_400_000L;
    private static final long MAX_RULE_AGE = 36_500L * DAY;
    private static final int RECORD_LIMIT = 256, PAIR_LIMIT = 128, PIN_LIMIT = 64;
    public static final int SCHEMA_VERSION = 4;
    public static final int MAX_STATE_BYTES = 128 * 1024;
    private static final int STATE_MAGIC = 0x43324c53; // C2LS, private portable statistics, not native history.

    public static final class Snapshot {
        public final String text;
        public final int offset, cursor;
        public Snapshot(String text, int offset, int cursor) {
            this.text = text; this.offset = offset; this.cursor = cursor;
        }
        boolean valid() { return text != null && text.length() <= 2048 && offset >= 0 &&
            cursor >= 0 && cursor <= text.length() && (long) offset + text.length() <= Integer.MAX_VALUE; }
        @Override public boolean equals(Object obj) {
            if (!(obj instanceof Snapshot)) return false;
            Snapshot s=(Snapshot)obj;
            return offset==s.offset && cursor==s.cursor && Objects.equals(text,s.text);
        }
        @Override public int hashCode() { return Objects.hash(text,offset,cursor); }
    }
    /** Identity supplied only by the native commit that was independently read back. */
    public static final class NativeReceipt {
        public final String epoch;
        public final long id;
        public NativeReceipt(String epoch,long id) {
            if(epoch==null || !epoch.matches("[0-9a-f]{32}") ||
                epoch.equals("00000000000000000000000000000000") || id<=0)
                throw new IllegalArgumentException("Invalid native receipt");
            this.epoch=epoch;this.id=id;
        }
        @Override public boolean equals(Object other) {
            if(!(other instanceof NativeReceipt))return false;
            NativeReceipt r=(NativeReceipt)other;return id==r.id && epoch.equals(r.epoch);
        }
        @Override public int hashCode(){return Objects.hash(epoch,id);}
    }
    /** Terminal native results; retryable failures must not be acknowledged. */
    public enum WithdrawalOutcome { APPLIED, UNAVAILABLE }
    private static final class Record {
        final long id, at; final String query, word; boolean retracted;
        NativeReceipt receipt; WithdrawalOutcome withdrawal;
        Record(long id, long at, String query, String word) { this.id=id; this.at=at; this.query=query; this.word=word; }
        Record copy() { Record r=new Record(id,at,query,word); r.retracted=retracted;
            r.receipt=receipt;r.withdrawal=withdrawal;return r; }
    }
    private static final class Pair {
        final Set<Long> evidence=new LinkedHashSet<>(); long at;
        Pair copy() { Pair p=new Pair(); p.evidence.addAll(evidence); p.at=at; return p; }
    }
    /** Only the correction words, query and hashed local context are retained. */
    private static final class DurableRule {
        int confirmations; boolean suppressed; long at; boolean pinned;
        DurableRule copy() { DurableRule r=new DurableRule();r.confirmations=confirmations;r.suppressed=suppressed;r.at=at;r.pinned=pinned;return r; }
    }
    private static final class Pending {
        final Record record; final Snapshot before,after; int remaining; long seen; boolean deleted;
        Pending(Record record, Snapshot before, Snapshot after) {
            this.record=record; this.before=before; this.after=after;
            remaining=record.word.length(); seen=record.at;
        }
    }
    private final LinkedHashMap<Long,Record> records=new LinkedHashMap<>();
    private final LinkedHashMap<String,Pair> pairs=new LinkedHashMap<>();
    private final LinkedHashMap<String,DurableRule> durable=new LinkedHashMap<>();
    private Pending pending;
    private long nextId, checkpointId, mutationVersion;
    private LinkedHashMap<Long,Record> savedRecords;
    private LinkedHashMap<String,Pair> savedPairs;
    private LinkedHashMap<String,DurableRule> savedDurable;

    /** Abandon only transient editor evidence; unrelated local statistics remain intact. */
    public synchronized void resetSession() { pending=null; }

    /** Exact, independently read-back native commit, in a permitted ordinary text editor only. */
    public synchronized void committed(String query, String word, Snapshot before, Snapshot after,
                                       long now, Set<String> protectedWords) {
        committed(query,word,before,after,now,protectedWords,null);
    }

    /** Null receipt is observe-only. Validation never upgrades an earlier unbound record. */
    public synchronized void committed(String query, String word, Snapshot before, Snapshot after,
                                       long now, Set<String> protectedWords, NativeReceipt receipt) {
        if (query==null || !query.matches("[a-z]{1,64}") || !han(word) || now<0 || protectedWords==null ||
            protectedWords.contains(word) || before==null || after==null || !before.valid() || !after.valid() ||
            before.offset!=after.offset || after.cursor!=before.cursor+word.length() ||
            !after.text.equals(before.text.substring(0,before.cursor)+word+before.text.substring(before.cursor))) {
            pending=null; return;
        }
        Pending old=pending;
        if (old!=null && old.record.at==now && old.record.query.equals(query) && old.record.word.equals(word) &&
            old.before.equals(before) && old.after.equals(after)) return;
        if(receipt!=null && (hasReceipt(records.values(),receipt) ||
            (savedRecords!=null && hasReceipt(savedRecords.values(),receipt)))) {pending=null;return;}
        if (nextId==Long.MAX_VALUE) { pending=null; return; }
        Record record=new Record(++nextId,now,query,word);
        record.receipt=receipt;
        records.put(record.id,record);
        mutationVersion++;
        if (old!=null && old.deleted && now>=old.seen && now-old.record.at<=WINDOW &&
            old.before.equals(before) && old.record.query.equals(query) && !old.record.word.equals(word) &&
            !protectedWords.contains(old.record.word)) {
            String context=context(before);
            String key=query+"|"+old.record.word+"|"+word+"|"+context;
            String inverse=query+"|"+word+"|"+old.record.word+"|"+context;
            recordDurableCorrection(key,now);
            Pair reverse=pairs.get(inverse);
            // A newly confirmed direction cannot immediately oscillate due to a few backtracks.
            if (reverse==null || reverse.evidence.size()<3 || now-reverse.at>=10*60_000L) {
                Pair pair=pairs.get(key);
                if (pair==null || now<pair.at || now-pair.at>PAIR_WINDOW) {
                    pair=new Pair(); pairs.put(key,pair);
                }
                pair.at=now;
                pair.evidence.removeIf(id -> !records.containsKey(id));
                if (pair.evidence.size()<RECORD_LIMIT) pair.evidence.add(old.record.id);
                if (pair.evidence.size()>=3) {
                    for (long id:pair.evidence) {
                        Record wrong=records.get(id);
                        if (wrong!=null) wrong.retracted=true; // own records only; never native forget()
                    }
                }
            }
        }
        pending=new Pending(record,before,after);
        while (records.size()>RECORD_LIMIT) records.remove(records.keySet().iterator().next());
        while (pairs.size()>PAIR_LIMIT) pairs.remove(pairs.keySet().iterator().next());
        pairs.entrySet().removeIf(e->now>=e.getValue().at && now-e.getValue().at>PAIR_WINDOW);
    }

    private void recordDurableCorrection(String key,long now) {
        String[] fields=key.split("\\|",-1);
        boolean conflicted=false;
        // A contrary or alternate explicit correction immediately disables the
        // previously learned automatic direction, even before a new one matures.
        for(Map.Entry<String,DurableRule> entry:durable.entrySet()) {
            if(entry.getKey().equals(key)) continue;
            if(entry.getValue().pinned) continue;
            String[] previous=entry.getKey().split("\\|",-1);
            if(previous.length==4 && previous[0].equals(fields[0]) && previous[3].equals(fields[3]) &&
                (previous[1].equals(fields[1]) ||
                    (previous[1].equals(fields[2]) && previous[2].equals(fields[1])))) {
                DurableRule rule=entry.getValue();
                // Only a currently active competing rule blocks this event.
                // A rule already suppressed by an earlier contrary correction
                // must not prevent the new direction from ever reaching three
                // independent confirmations.
                conflicted |= !rule.suppressed && rule.confirmations>=3;
                rule.suppressed=true;rule.confirmations=0;rule.at=now;
            }
        }
        DurableRule rule=durable.remove(key);
        if(rule==null) rule=new DurableRule();
        if(!rule.pinned) {
            rule.at=now;rule.confirmations=Math.min(3,rule.confirmations+1);
            if(conflicted) {rule.suppressed=true;rule.confirmations=Math.min(2,rule.confirmations);}
            else if(rule.confirmations>=3) rule.suppressed=false;
        }
        durable.put(key,rule);
        trimDurable();
    }

    /** Only an exact suffix deletion of the committed word can become a correction signal. */
    public synchronized void editorChanged(Snapshot current,long now) {
        Pending p=pending;
        if(p==null) return;
        if(current==null || !current.valid() || now<p.seen || now-p.record.at>WINDOW || current.offset!=p.before.offset) {
            pending=null; return;
        }
        p.seen=now;
        String prefix=p.before.text.substring(0,p.before.cursor), suffix=p.before.text.substring(p.before.cursor);
        int remaining=current.cursor-p.before.cursor;
        if(remaining<0 || remaining>p.remaining ||
            !current.text.equals(prefix+p.record.word.substring(0,remaining)+suffix)) {
            pending=null; return;
        }
        p.remaining=remaining;
        p.deleted=remaining==0;
    }

    /** Rebuilt temporary evidence score, not an override of the native language model. */
    public synchronized int temporaryWeight(String query,String word,long now) {
        int weight=0;
        for(Record r:records.values()) {
            if(!r.retracted && r.query.equals(query) && r.word.equals(word) && now>=r.at && now-r.at<7*DAY)
                weight+=Math.max(0,4-(int)((now-r.at)/DAY));
        }
        return Math.min(4,weight);
    }
    /** A user-fixed mapping always applies: never evicted, never disarmed by later edits. */
    public synchronized boolean pin(String key,long now) {
        if(now<0 || key==null) return false;
        String[] fields=key.split("\\|",-1);
        if(fields.length!=4 || !fields[0].matches("[a-z]{1,64}") || !han(fields[1]) || !han(fields[2]) ||
            fields[1].equals(fields[2]) || !fields[3].matches("[a-f0-9]{64}")) return false;
        DurableRule existing=durable.get(key);
        if(existing!=null && existing.pinned) return true;
        int fixed=0;
        for(DurableRule rule:durable.values()) if(rule.pinned) fixed++;
        if(fixed>=PIN_LIMIT) return false;
        DurableRule rule=existing!=null?existing:new DurableRule();
        rule.pinned=true;rule.confirmations=3;rule.suppressed=false;rule.at=now;
        durable.remove(key);durable.put(key,rule);
        mutationVersion++;
        return true;
    }
    /** Keys the user decided to keep, sorted so a settings list is stable. */
    public synchronized java.util.List<String> pinnedKeys() {
        java.util.ArrayList<String> keys = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String, DurableRule> entry : durable.entrySet())
            if (entry.getValue().pinned) keys.add(entry.getKey());
        java.util.Collections.sort(keys);
        return keys;
    }
    public synchronized boolean unpin(String key) {
        DurableRule rule=durable.get(key);
        if(rule==null || !rule.pinned) return false;
        rule.pinned=false;mutationVersion++;
        return true;
    }
    public synchronized boolean pinned(String key) {
        DurableRule rule=durable.get(key);
        return rule!=null && rule.pinned;
    }
    public synchronized int pinnedCount() { int n=0; for(DurableRule rule:durable.values()) if(rule.pinned) n++; return n; }
    /** Oldest un-fixed relation goes first; fixed ones are only dropped by their owner. */
    private void trimDurable() {
        while(durable.size()>PAIR_LIMIT) {
            String oldest=null;
            for(Map.Entry<String,DurableRule> entry:durable.entrySet())
                if(!entry.getValue().pinned) { oldest=entry.getKey(); break; }
            if(oldest==null) break;
            durable.remove(oldest);
        }
    }
    public synchronized int recordCount() { return records.size(); }
    /** Records whose evidence is fresh enough to present as recent activity. */
    public synchronized int recentRecordCount(long now, long windowMs) {
        int n=0;
        for(Record r:records.values()) if(now>=r.at && now-r.at<=windowMs) n++;
        return n;
    }
    public synchronized int retractedCount() { int n=0; for(Record r:records.values()) if(r.retracted)n++; return n; }
    public synchronized int appliedNativeCount() {
        int n=0;for(Record r:records.values())if(r.withdrawal==WithdrawalOutcome.APPLIED)n++;return n;
    }
    public synchronized int pendingNativeCount() {
        int n=0;for(Record r:records.values())if(r.retracted && r.receipt!=null && r.withdrawal==null)n++;return n;
    }
    public synchronized int suspectedPairCount() { return pairs.size(); }
    public synchronized long mutationVersion() { return mutationVersion; }

    /** A bounded match from explicit, repeated user corrections in exactly the same local context. */
    public static final class ExistingCorrection {
        public final int start,end;
        public final String original,replacement;
        public final long validUntil;
        public final String ruleKey;
        public final long ruleAt;
        ExistingCorrection(int start,int end,String original,String replacement,long validUntil,String ruleKey,long ruleAt) {
            this.start=start;this.end=end;this.original=original;this.replacement=replacement;
            this.validUntil=validUntil;
            this.ruleKey=ruleKey;
            this.ruleAt=ruleAt;
        }
    }
    private static final class MatchRule {
        final String[] fields; final String key; final long at;
        MatchRule(String[] fields,String key,long at){this.fields=fields;this.key=key;this.at=at;}
    }
    public ExistingCorrection existingCorrection(Snapshot current,long now,Set<String> protectedWords) {
        if(current==null || !current.valid() || now<0 || protectedWords==null) return null;
        // Copy only bounded qualifying rules under the model lock. Matching text,
        // hashing context and checking protected expressions happen outside it so
        // an active input event is not blocked by the scan.
        List<MatchRule> rules=new ArrayList<>();
        synchronized(this) {
            for(Map.Entry<String,DurableRule> entry:durable.entrySet()) {
                DurableRule rule=entry.getValue();
                if(now<rule.at || rule.suppressed || rule.confirmations<3) continue;
                String[] fields=entry.getKey().split("\\|",-1);
                if(fields.length!=4) continue;
                if(protectedWords.contains(fields[1]) || protectedWords.contains(fields[2])) continue;
                DurableRule reverse=durable.get(fields[0]+"|"+fields[2]+"|"+fields[1]+"|"+fields[3]);
                if(reverse!=null && !reverse.suppressed && reverse.confirmations>=3) continue;
                rules.add(new MatchRule(fields,entry.getKey(),rule.at));
            }
        }
        ExistingCorrection result=null;
        int examined=0;
        for(MatchRule rule:rules) {
            String[] fields=rule.fields;
            int at=current.text.indexOf(fields[1],Math.max(0,current.cursor-128));
            while(at>=0 && at+fields[1].length()<=current.cursor) {
                if(++examined>256) return null;
                int end=at+fields[1].length();
                if(!overlapsProtected(current.text,at,end,protectedWords)) {
                    String removed=current.text.substring(0,at)+current.text.substring(end);
                    if(context(new Snapshot(removed,current.offset,at)).equals(fields[3])) {
                        if(result!=null && (result.start!=at || result.end!=end || !result.replacement.equals(fields[2]))) return null;
                        result=new ExistingCorrection(at,end,fields[1],fields[2],Long.MAX_VALUE,rule.key,rule.at);
                    }
                }
                at=current.text.indexOf(fields[1],at+1);
            }
        }
        return result;
    }
    /** A successfully reverted automatic change must stay rejected after a restart. */
    public synchronized boolean suppressExistingCorrection(String key,long expectedAt) {
        DurableRule rule=durable.get(key);
        if(rule==null || rule.at!=expectedAt || rule.suppressed || rule.confirmations<3) return false;
        rule.suppressed=true;rule.confirmations=0;
        // User intent and native terminal acknowledgements outlive a Java checkpoint.
        if(savedDurable!=null && savedDurable.containsKey(key)) {
            DurableRule saved=savedDurable.get(key);saved.suppressed=true;saved.confirmations=0;
        }
        mutationVersion++;return true;
    }
    private static boolean overlapsProtected(String text,int start,int end,Set<String> protectedWords) {
        for(String word:protectedWords) {
            if(word==null || word.isEmpty()) continue;
            int at=text.indexOf(word,Math.max(0,start-word.length()+1));
            if(at>=0 && at<end && at+word.length()>start) return true;
        }
        return false;
    }

    /** Fresh fixed/protected words are mandatory on every drain. At most 256 IDs, no native writes. */
    public synchronized Map<String,List<Long>> pendingNativeWithdrawals(Set<String> protectedWords) {
        if(protectedWords==null)return Collections.emptyMap();
        Map<String,List<Long>> grouped=new LinkedHashMap<>();
        for(Record r:records.values()) if(r.retracted && r.receipt!=null && r.withdrawal==null &&
            !protectedWords.contains(r.word))
            grouped.computeIfAbsent(r.receipt.epoch,key->new ArrayList<>()).add(r.receipt.id);
        grouped.replaceAll((key,ids)->Collections.unmodifiableList(ids));
        return Collections.unmodifiableMap(grouped);
    }

    /** Only IDs actually resolved by the caller may be acknowledged; transient errors remain pending. */
    public synchronized void acknowledgeNativeWithdrawals(String epoch,Collection<Long> ids,WithdrawalOutcome outcome) {
        if(epoch==null || ids==null || outcome==null || ids.size()>RECORD_LIMIT)return;
        Set<Long> requested=new HashSet<>(ids);boolean changed=false;
        for(Record r:records.values()) if(r.retracted && r.receipt!=null && r.withdrawal==null &&
            r.receipt.epoch.equals(epoch) && requested.contains(r.receipt.id)) {
            r.withdrawal=outcome;changed=true;
        }
        // A drained record may have been evicted while the native call was in flight.
        // Native effects cannot be rolled back by a Java statistics checkpoint, even
        // when that checkpoint predates the evidence threshold.
        if(savedRecords!=null) for(Record saved:savedRecords.values())
            if(saved.receipt!=null && saved.withdrawal==null && saved.receipt.epoch.equals(epoch) &&
                requested.contains(saved.receipt.id)){saved.withdrawal=outcome;changed=true;}
        if(changed)mutationVersion++;
    }

    /** Required for external/imported state: imported identities never authorize native mutation. */
    public synchronized void stripNativeBindings() {
        boolean changed=false;
        for(Record r:records.values())if(r.receipt!=null){r.receipt=null;r.withdrawal=null;changed=true;}
        if(savedRecords!=null)for(Record r:savedRecords.values()){r.receipt=null;r.withdrawal=null;}
        if(changed)mutationVersion++;
    }
    private static boolean hasReceipt(Collection<Record> records,NativeReceipt receipt) {
        for(Record r:records)if(receipt.equals(r.receipt))return true;return false;
    }
    public synchronized long checkpoint() {
        savedRecords=new LinkedHashMap<>(); records.forEach((id,r)->savedRecords.put(id,r.copy()));
        savedPairs=new LinkedHashMap<>(); pairs.forEach((key,p)->savedPairs.put(key,p.copy()));
        savedDurable=new LinkedHashMap<>(); durable.forEach((key,r)->savedDurable.put(key,r.copy()));
        return ++checkpointId;
    }
    public synchronized boolean rollback(long id) {
        if(savedRecords==null || id!=checkpointId) return false;
        records.clear(); records.putAll(savedRecords); pairs.clear(); pairs.putAll(savedPairs);
        durable.clear();durable.putAll(savedDurable);
        savedRecords=null; savedPairs=null; savedDurable=null; pending=null; mutationVersion++; return true;
    }
    /**
     * Forget everything the engine inferred, but never a mapping the user fixed.
     * Pinned rules are the user own decision (see {@link #pin}) and are only dropped
     * by {@link #unpin}; temporary evidence, inferred pairs and undo snapshots do not survive.
     */
    public synchronized void clear() {
        records.clear(); pairs.clear();
        durable.entrySet().removeIf(entry -> !entry.getValue().pinned);
        pending=null; savedRecords=null; savedPairs=null; savedDurable=null; mutationVersion++;
    }

    /** Full editor snapshots, pending deletes and rollback snapshots never enter this portable state. */
    public synchronized byte[] toState(long wallNow,long elapsedNow) throws IOException {
        if(wallNow<0 || elapsedNow<0) throw new IOException("Invalid state clock");
        LinkedHashMap<Long,Record> live=new LinkedHashMap<>();
        for(Record record:records.values()) {
            long age=elapsedNow-record.at;
            if(age<0) throw new IOException("Learning clock moved backwards");
            if(age<7*DAY) live.put(record.id,record);
        }
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        DataOutputStream output=new DataOutputStream(bytes);
        output.writeInt(STATE_MAGIC);output.writeInt(SCHEMA_VERSION);output.writeLong(wallNow);output.writeLong(nextId);
        output.writeInt(live.size());
        // Sorted ids keep the state byte-stable: two devices that learned the same thing in a
        // different order must produce the same bytes, otherwise every sync looks like an edit.
        List<Long> liveIds=new ArrayList<>(live.keySet());Collections.sort(liveIds);
        for(long id:liveIds) {
            Record record=live.get(id);
            output.writeLong(record.id);output.writeLong(elapsedNow-record.at);output.writeUTF(record.query);
            output.writeUTF(record.word);output.writeBoolean(record.retracted);
            output.writeBoolean(record.receipt!=null);
            if(record.receipt!=null) {
                output.writeUTF(record.receipt.epoch);output.writeLong(record.receipt.id);
                output.writeByte(record.withdrawal==null?0:record.withdrawal==WithdrawalOutcome.APPLIED?1:2);
            }
        }
        LinkedHashMap<String,Pair> livePairs=new LinkedHashMap<>();
        for(Map.Entry<String,Pair> entry:pairs.entrySet()) {
            Pair pair=entry.getValue();long age=elapsedNow-pair.at;
            if(age<0) throw new IOException("Correction clock moved backwards");
            if(age>PAIR_WINDOW) continue;
            Pair kept=new Pair();kept.at=pair.at;
            for(long id:pair.evidence) if(live.containsKey(id)) kept.evidence.add(id);
            if(!kept.evidence.isEmpty()) livePairs.put(entry.getKey(),kept);
        }
        output.writeInt(livePairs.size());
        for(Map.Entry<String,Pair> entry:new TreeMap<>(livePairs).entrySet()) {
            output.writeUTF(entry.getKey());output.writeLong(elapsedNow-entry.getValue().at);
            output.writeInt(entry.getValue().evidence.size());
            for(long id:entry.getValue().evidence) output.writeLong(id);
        }
        output.writeInt(durable.size());
        for(Map.Entry<String,DurableRule> entry:new TreeMap<>(durable).entrySet()) {
            DurableRule rule=entry.getValue();
            long age;
            try { age=Math.subtractExact(elapsedNow,rule.at); }
            catch(ArithmeticException bad) { throw new IOException("Invalid durable correction clock",bad); }
            if(age<0) throw new IOException("Durable correction clock moved backwards");
            output.writeUTF(entry.getKey());output.writeLong(Math.min(MAX_RULE_AGE,age));
            output.writeByte(rule.confirmations);output.writeBoolean(rule.suppressed);
            output.writeByte(rule.pinned ? 1 : 0);
        }
        output.flush();
        byte[] body=bytes.toByteArray();
        if(body.length+32>MAX_STATE_BYTES) throw new IOException("Learning state too large");
        output.write(digest(body));output.flush();return bytes.toByteArray();
    }

    /** Validate entirely before returning a replacement. Rebase ages across reboot; never revive expired data. */
    /** Schema marker of a validated state so callers can rewrite legacy files exactly once. */
    public static int schemaOf(byte[] state) throws IOException {
        if(state==null || state.length<64 || state.length>MAX_STATE_BYTES)
            throw new IOException("Invalid learning state size");
        byte[] body=Arrays.copyOf(state,state.length-32);
        if(!MessageDigest.isEqual(digest(body),Arrays.copyOfRange(state,state.length-32,state.length)))
            throw new IOException("Learning state checksum mismatch");
        DataInputStream input=new DataInputStream(new ByteArrayInputStream(body));
        if(input.readInt()!=STATE_MAGIC)throw new IOException("Unsupported learning state magic");
        int schema=input.readInt();
        if(schema<1 || schema>SCHEMA_VERSION) throw new IOException("Unsupported learning state version");
        return schema;
    }

    public static CorrectionLearning fromState(byte[] state,long wallNow,long elapsedNow) throws IOException {
        if(state==null || state.length<64 || state.length>MAX_STATE_BYTES || wallNow<0 || elapsedNow<0)
            throw new IOException("Invalid learning state size or clock");
        byte[] body=Arrays.copyOf(state,state.length-32);
        if(!MessageDigest.isEqual(digest(body),Arrays.copyOfRange(state,state.length-32,state.length)))
            throw new IOException("Learning state checksum mismatch");
        DataInputStream input=new DataInputStream(new ByteArrayInputStream(body));
        if(input.readInt()!=STATE_MAGIC)throw new IOException("Unsupported learning state magic");
        int schema=input.readInt();
        if(schema<1 || schema>SCHEMA_VERSION) throw new IOException("Unsupported learning state version");
        long exportedWall=input.readLong(),lastId=input.readLong();
        if(exportedWall<0 || wallNow<exportedWall || lastId<0 || lastId==Long.MAX_VALUE)
            throw new IOException("Learning state clock or identity invalid");
        long passed=wallNow-exportedWall;
        CorrectionLearning loaded=new CorrectionLearning();loaded.nextId=lastId;
        int count=count(input,RECORD_LIMIT);long previous=0;
        Map<Long,Record> allRecords=new HashMap<>();
        Set<NativeReceipt> receipts=new HashSet<>();
        for(int i=0;i<count;i++) {
            long id=input.readLong(),age=input.readLong();String query=input.readUTF(),word=input.readUTF();
            int flag=input.readUnsignedByte();
            if(id<=previous || id>lastId || age<0 || age>=7*DAY || !query.matches("[a-z]{1,64}") || !han(word) || flag>1)
                throw new IOException("Invalid temporary learning record");
            previous=id;
            // Addition is bounded before use, so untrusted timestamps cannot overflow the age.
            long totalAge=passed>=7*DAY ? 7*DAY : Math.min(7*DAY,age+passed);
            Record record=new Record(id,elapsedNow-totalAge,query,word);record.retracted=flag==1;
            if(schema>=2) {
                int bound=input.readUnsignedByte();
                if(bound>1)throw new IOException("Invalid native binding flag");
                if(bound==1) {
                    try {record.receipt=new NativeReceipt(input.readUTF(),input.readLong());}
                    catch(IllegalArgumentException bad){throw new IOException("Invalid native binding",bad);}
                    int outcome=input.readUnsignedByte();
                    // A rollback may restore pre-threshold statistics while retaining a terminal
                    // native acknowledgement. It must still suppress a future withdrawal.
                    if(outcome>2 || !receipts.add(record.receipt))
                        throw new IOException("Invalid or duplicate native binding");
                    record.withdrawal=outcome==0?null:outcome==1?WithdrawalOutcome.APPLIED:WithdrawalOutcome.UNAVAILABLE;
                }
            }
            allRecords.put(id,record);
            if(totalAge<7*DAY) loaded.records.put(id,record);
        }
        Set<String> seenKeys=new HashSet<>();Set<Long> assigned=new HashSet<>();
        int pairCount=count(input,PAIR_LIMIT);
        for(int i=0;i<pairCount;i++) {
            String key=input.readUTF();String[] fields=key.split("\\|",-1);long age=input.readLong();
            if(fields.length!=4 || !fields[0].matches("[a-z]{1,64}") || !han(fields[1]) || !han(fields[2]) ||
                fields[1].equals(fields[2]) || !fields[3].matches("[a-f0-9]{64}") || !seenKeys.add(key) || age<0 || age>PAIR_WINDOW)
                throw new IOException("Invalid correction relation");
            int evidenceCount=count(input,RECORD_LIMIT);
            if(evidenceCount==0) throw new IOException("Empty correction evidence");
            long totalAge=passed>PAIR_WINDOW ? PAIR_WINDOW+1 : age+passed;
            Pair pair=new Pair();pair.at=elapsedNow-totalAge;
            for(int j=0;j<evidenceCount;j++) {
                long id=input.readLong();Record record=allRecords.get(id);
                if(record==null || !record.query.equals(fields[0]) || !record.word.equals(fields[1]) ||
                    !assigned.add(id) || (evidenceCount>=3 && !record.retracted))
                    throw new IOException("Invalid correction record reference");
                if(loaded.records.containsKey(id)) pair.evidence.add(id);
            }
            if(totalAge<=PAIR_WINDOW && !pair.evidence.isEmpty()) loaded.pairs.put(key,pair);
            // Preserve old-format expiration semantics: only still-live proven
            // relations can migrate. Do not revive a temporary rule from an
            // expired backup just because the new representation is durable.
            if(schema<3 && totalAge<=PAIR_WINDOW && evidenceCount>=3) {
                DurableRule rule=new DurableRule();rule.confirmations=3;rule.at=pair.at;
                loaded.durable.put(key,rule);
            }
        }
        if(schema>=3) {
            Set<String> seenRules=new HashSet<>();
            int ruleCount=count(input,PAIR_LIMIT+PIN_LIMIT);
            for(int i=0;i<ruleCount;i++) {
                String key=input.readUTF();String[] fields=key.split("\\|",-1);long age=input.readLong();
                int confirmations=input.readUnsignedByte(), suppressed=input.readUnsignedByte();
                int pinnedFlag=schema>=4 ? input.readUnsignedByte() : 0;
                boolean pinned=pinnedFlag==1;
                if(fields.length!=4 || !fields[0].matches("[a-z]{1,64}") || !han(fields[1]) || !han(fields[2]) ||
                    fields[1].equals(fields[2]) || !fields[3].matches("[a-f0-9]{64}") || !seenRules.add(key) ||
                    age<0 || age>MAX_RULE_AGE || confirmations>3 || suppressed>1 || pinnedFlag>1 ||
                    (pinned && (confirmations!=3 || suppressed==1)) ||
                    (suppressed==1 && confirmations>=3) || (suppressed==0 && confirmations==0))
                    throw new IOException("Invalid durable correction relation");
                long totalAge=passed>=MAX_RULE_AGE ? MAX_RULE_AGE : Math.min(MAX_RULE_AGE,age+passed);
                DurableRule rule=new DurableRule();rule.at=elapsedNow-totalAge;
                rule.confirmations=confirmations;rule.suppressed=suppressed==1;rule.pinned=pinned;
                loaded.durable.put(key,rule);
            }
        }
        if(input.available()!=0) throw new IOException("Trailing learning state data");
        return loaded;
    }
    private static int count(DataInputStream input,int limit) throws IOException {
        int value=input.readInt();if(value<0 || value>limit)throw new IOException("Learning state count exceeds limit");return value;
    }
    private static byte[] digest(byte[] data) {
        try {return MessageDigest.getInstance("SHA-256").digest(data);}
        catch(NoSuchAlgorithmException impossible) {throw new AssertionError(impossible);}
    }
    private static boolean han(String text) {
        if(text==null || text.isEmpty() || text.length()>16) return false;
        for(int i=0;i<text.length();i++) if(text.charAt(i)<0x4e00 || text.charAt(i)>0x9fff) return false;
        return true;
    }
    private static String context(Snapshot s) {
        // Never retain full sentences in the statistics map.
        String left=s.text.substring(Math.max(0,s.cursor-8),s.cursor);
        String right=s.text.substring(s.cursor,Math.min(s.text.length(),s.cursor+8));
        try {
            byte[] hash=MessageDigest.getInstance("SHA-256").digest((left+"\u0000"+right).getBytes(StandardCharsets.UTF_8));
            char[] hex="0123456789abcdef".toCharArray();
            char[] out=new char[hash.length*2];
            for(int i=0;i<hash.length;i++){int value=hash[i]&255;out[i*2]=hex[value>>>4];out[i*2+1]=hex[value&15];}
            return new String(out);
        } catch(NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
