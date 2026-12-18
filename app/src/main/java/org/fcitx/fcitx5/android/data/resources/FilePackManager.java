/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.resources;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Explicit, streamed installs into app-owned storage. A validated revision replaces a pair together. */
public final class FilePackManager {
    public static final class Artifact {
        public final String name,url,sha256; public final long bytes;
        public Artifact(String name,String url,long bytes,String sha256) {
            if(!name.matches("[a-zA-Z0-9_.-]+")||name.equals(".")||name.equals("..")||!url.startsWith("https://")||bytes<=0||!sha256.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Invalid pinned artifact");
            this.name=name;this.url=url;this.bytes=bytes;this.sha256=sha256;
        }
    }
    public static final class Manifest {
        public final String pair,revision;public final List<Artifact> files;public final long bytes;
        public Manifest(String pair,String revision,List<Artifact> files) {
            if(!pair.matches("[a-z0-9][a-z0-9-]{0,63}")||!revision.matches("[a-f0-9]{40}|[a-f0-9]{64}")||files.isEmpty())throw new IllegalArgumentException("Invalid pinned revision");
            Set<String> names=new HashSet<>();long size=0;
            for(Artifact f:files){if(!names.add(f.name)||Long.MAX_VALUE-size<f.bytes)throw new IllegalArgumentException("Invalid artifacts");size+=f.bytes;}
            this.pair=pair;this.revision=revision;this.files=Collections.unmodifiableList(new ArrayList<>(files));this.bytes=size;
        }
    }
    public static final class Cancellation {
        private volatile boolean cancelled;private Runnable abort;
        public synchronized void cancel(){cancelled=true;if(abort!=null)abort.run();}
        public synchronized void abortWith(Runnable action){abort=action;if(cancelled&&action!=null)action.run();}
        public boolean isCancelled(){return cancelled;}
        public void check(){if(cancelled||Thread.currentThread().isInterrupted())throw new CancellationException("Download cancelled");}
    }
    public interface Source {
        InputStream open(String url,Cancellation cancelled)throws IOException;
        /** Ordered URLs for one pinned artifact. Each attempt must supply the complete artifact. */
        default List<String> downloadUrls(String url) { return Collections.singletonList(url); }
        /** Byte-range request; sources that cannot serve ranges throw [UnsupportedOperationException]. */
        default InputStream openRange(String url,long start,long end,Cancellation cancelled)throws IOException{throw new UnsupportedOperationException("ranges unsupported");}
    }
    public interface Progress { void update(long downloaded,long total,String file); }
    public static final class HttpsSource implements Source {
        public InputStream open(String url,Cancellation cancelled)throws IOException { return open(url,cancelled,-1,-1); }
        public InputStream openRange(String url,long start,long end,Cancellation cancelled)throws IOException { return open(url,cancelled,start,end); }
        private InputStream open(String url,Cancellation cancelled,long rangeStart,long rangeEnd)throws IOException {
            boolean ranged=rangeStart>=0&&rangeEnd>=rangeStart;
            cancelled.check();URL target=new URL(url);HttpURLConnection connection=null;
            // Hugging Face resolves immutable paths to signed CDN links. Only HTTPS redirects are allowed.
            for(int redirect=0;redirect<6;redirect++) {
                if(!target.getProtocol().equals("https"))throw new IOException("Insecure model redirect");
                connection=(HttpURLConnection)target.openConnection();connection.setConnectTimeout(15000);connection.setReadTimeout(15000);
                connection.setInstanceFollowRedirects(false);connection.setRequestProperty("Accept-Encoding","identity");
                if(ranged)connection.setRequestProperty("Range","bytes="+rangeStart+"-"+rangeEnd);
                HttpURLConnection active=connection;cancelled.abortWith(active::disconnect);cancelled.check();int status=connection.getResponseCode();
                if(status>=300&&status<400){String location=connection.getHeaderField("Location");connection.disconnect();if(location==null)throw new IOException("Missing model redirect");target=new URL(target,location);continue;}
                if(ranged&&status!=206){connection.disconnect();throw new IOException("Range request rejected: HTTP "+status);}
                if(!ranged&&status!=200){connection.disconnect();throw new IOException("Model server HTTP "+status);}
                InputStream input=connection.getInputStream();HttpURLConnection finalConnection=connection;
                return new FilterInputStream(input){public void close()throws IOException{finalConnection.disconnect();try{super.close();}finally{cancelled.abortWith(null);}}};
            }
            if(connection!=null)connection.disconnect();cancelled.abortWith(null);throw new IOException("Too many model redirects");
        }
    }
    /** Separate UI operations construct new managers for the same app-owned cache. */
    private static final class RootState {
        final Set<File> activeStages = new HashSet<>();
    }

    private static final Map<File, RootState> ROOT_STATES = new ConcurrentHashMap<>();
    private final File root;
    private final Source source;
    private final RootState state;

    public FilePackManager(File root, Source source) {
        this.root = canonicalRoot(root);
        this.source = source;
        this.state = ROOT_STATES.computeIfAbsent(this.root, unused -> new RootState());
        synchronized (state) {
            recoverInterruptedInstalls();
        }
    }

    private static File canonicalRoot(File root) {
        try {
            return root.getCanonicalFile();
        } catch (IOException unavailable) {
            return root.getAbsoluteFile();
        }
    }

    private void recoverInterruptedInstalls() {
        File[] children=root.listFiles();if(children==null)return;
        for(File child:children) {
            String name=child.getName();
            java.util.regex.Matcher backup=java.util.regex.Pattern.compile("\\.([a-z0-9][a-z0-9-]{0,63})-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}\\.old").matcher(name);
            boolean matched=backup.matches();
            if(!matched){backup=java.util.regex.Pattern.compile("\\.([a-z]{2,3}-[a-z]{2,3})-.*\\.old").matcher(name);matched=backup.matches();}
            if(matched){File destination=directory(backup.group(1));if(destination.exists())remove(child);else child.renameTo(destination);}
            else if(name.startsWith(".")&&name.endsWith(".partial")&&!state.activeStages.contains(child))remove(child);
        }
    }
    private File directory(String pair){if(!pair.matches("[a-z0-9][a-z0-9-]{0,63}"))throw new IllegalArgumentException("Invalid pair");return new File(root,pair);}
    private static MessageDigest digest(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}}
    private static String hex(byte[] bytes){StringBuilder text=new StringBuilder();for(byte b:bytes)text.append(String.format(Locale.ROOT,"%02x",b&255));return text.toString();}
    private static String hash(File file)throws IOException {MessageDigest digest=digest();try(InputStream input=new FileInputStream(file)){byte[] buffer=new byte[65536];int read;while((read=input.read(buffer))!=-1)digest.update(buffer,0,read);}return hex(digest.digest());}
    public File validatedDirectory(Manifest manifest)throws IOException {
        synchronized(state) {
            File folder=directory(manifest.pair);Properties marker=new Properties();File installed=new File(folder,"installed.properties");
            if(!installed.isFile())return null;try(InputStream input=new FileInputStream(installed)){marker.load(input);}
            if(!manifest.revision.equals(marker.getProperty("revision")))return null;
            for(Artifact artifact:manifest.files){File file=new File(folder,artifact.name);if(!file.isFile()||file.length()!=artifact.bytes||!hash(file).equals(artifact.sha256))return null;}
            return folder;
        }
    }
    public interface VerifiedOperation<T> { T run(File directory)throws Exception; }
    /** Hold the cache lock used by install/delete until both sessions are open. */
    public <T> T withValidatedDirectory(Manifest manifest,VerifiedOperation<T> operation)throws Exception {
        synchronized(state) {
            File folder=validatedDirectory(manifest);
            return folder==null?null:operation.run(folder);
        }
    }
    public boolean hasFiles(String pair){synchronized(state){return directory(pair).isDirectory();}}
    public String installedRevision(String pair)throws IOException {
        synchronized(state){File marker=new File(directory(pair),"installed.properties");if(!marker.isFile())return "";Properties data=new Properties();try(InputStream input=new FileInputStream(marker)){data.load(input);}return data.getProperty("revision","");}
    }
    private static final long PARALLEL_THRESHOLD=4L*1024*1024;
    private static final int PARALLEL_PARTS=4;
    /** Mirror hosts throttle one connection; four range requests finish large packs faster. */
    private void downloadRanged(Artifact artifact,String url,File target,Cancellation cancelled,Progress progress,long base,long total)throws IOException {
        int parts=PARALLEL_PARTS;long chunk=(artifact.bytes+parts-1)/parts;
        ExecutorService pool=Executors.newFixedThreadPool(parts);
        AtomicLong written=new AtomicLong();AtomicLong reported=new AtomicLong();
        List<Future<?>> tasks=new ArrayList<>(parts);
        try (RandomAccessFile file = new RandomAccessFile(target, "rw")) {
            file.setLength(artifact.bytes);
            FileChannel channel = file.getChannel();
            for(int index=0;index<parts;index++) {
                final int part=index;
                tasks.add(pool.submit(() -> {
                    long start=part*chunk,end=Math.min(artifact.bytes-1,start+chunk-1);
                    try(InputStream input=source.openRange(url,start,end,cancelled)) {
                        long position = start;
                        ByteBuffer buffer = ByteBuffer.allocate(65536);
                        int read;
                        while ((read = input.read(buffer.array())) != -1) {
                            cancelled.check();
                            if (read > end + 1 - position) throw new IOException("Range exceeds requested bounds");
                            buffer.position(0);
                            buffer.limit(read);
                            while (buffer.hasRemaining()) {
                                cancelled.check();
                                position += channel.write(buffer, position);
                            }
                            long done = written.addAndGet(read);
                            if (done - reported.get() >= 512 * 1024) {
                                reported.set(done);
                                progress.update(base + done,total,artifact.name);
                            }
                        }
                        if (position != end + 1) throw new IOException("Range download incomplete");
                    }catch(IOException failure){throw new UncheckedIOException(failure);}
                    return null;
                }));
            }
            for(Future<?> task:tasks) {
                try{task.get();}catch(ExecutionException failure) {
                    Throwable cause=failure.getCause();
                    if(cause instanceof UncheckedIOException)throw ((UncheckedIOException)cause).getCause();
                    if(cause instanceof RuntimeException)throw (RuntimeException)cause;
                    if(cause instanceof Error)throw (Error)cause;
                    throw new IOException(cause);
                }catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException("Interrupted",interrupted);}
            }
        }finally{pool.shutdownNow();}
        if(written.get()!=artifact.bytes)throw new IOException("Range download incomplete");
    }

    private void downloadArtifact(Artifact artifact, File target, Cancellation cancelled,
                                  Progress progress, long base, long total) throws IOException {
        IOException lastFailure = null;
        for (String url : source.downloadUrls(artifact.url)) {
            cancelled.check();
            progress.update(base, total, artifact.name);
            try {
                downloadFromUrl(artifact, url, target, cancelled, progress, base, total);
                return;
            } catch (IOException failure) {
                cancelled.check();
                if (lastFailure != null && lastFailure != failure) failure.addSuppressed(lastFailure);
                lastFailure = failure;
            }
        }
        if (lastFailure != null) throw lastFailure;
        throw new IOException("No download source for " + artifact.name);
    }

    private void downloadFromUrl(Artifact artifact, String url, File target, Cancellation cancelled,
                                 Progress progress, long base, long total) throws IOException {
        if (artifact.bytes >= PARALLEL_THRESHOLD) {
            // Range workers from a failed attempt must never write into a later attempt's file.
            File ranged = File.createTempFile(".range-", ".tmp", target.getParentFile());
            try {
                boolean verified;
                try {
                    downloadRanged(artifact, url, ranged, cancelled, progress, base, total);
                    verified = ranged.length() == artifact.bytes && hash(ranged).equals(artifact.sha256);
                } catch (UnsupportedOperationException | IOException failure) {
                    verified = false;
                }
                if (verified) {
                    cancelled.check();
                    if ((target.exists() && !target.delete()) || !ranged.renameTo(target)) {
                        throw new IOException("Cannot stage validated artifact: " + artifact.name);
                    }
                    return;
                }
            } finally {
                ranged.delete();
            }
            cancelled.check();
            progress.update(base, total, artifact.name);
        }

        MessageDigest digest = digest();
        long count = 0;
        try (InputStream input = source.open(url, cancelled);
             FileOutputStream output = new FileOutputStream(target)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = input.read(buffer)) != -1) {
                cancelled.check();
                if (read == 0) continue;
                count += read;
                if (count > artifact.bytes) throw new IOException("Model size exceeds manifest");
                output.write(buffer, 0, read);
                digest.update(buffer, 0, read);
                progress.update(base + count, total, artifact.name);
            }
            output.getFD().sync();
        }
        cancelled.check();
        if (count != artifact.bytes || !hex(digest.digest()).equals(artifact.sha256)) {
            throw new IOException("Model SHA-256 validation failed: " + artifact.name);
        }
    }
    public File download(Manifest manifest,Cancellation cancelled,Progress progress)throws IOException {
        cancelled.check();
        final File stage;
        synchronized (state) {
            if (!root.isDirectory() && !root.mkdirs()) throw new IOException("Cannot create model storage");
            stage = new File(root, "." + manifest.pair + "-" + UUID.randomUUID() + ".partial");
            if (!stage.mkdir()) throw new IOException("Cannot create download staging");
            state.activeStages.add(stage);
        }
        long completed=0;
        try {
            for(Artifact artifact:manifest.files) {
                downloadArtifact(artifact, new File(stage, artifact.name), cancelled, progress, completed, manifest.bytes);
                completed+=artifact.bytes;
            }
            Properties marker=new Properties();marker.setProperty("revision",manifest.revision);marker.setProperty("pair",manifest.pair);
            try(FileOutputStream output=new FileOutputStream(new File(stage,"installed.properties"))){marker.store(output,"Validated immutable model revision");output.getFD().sync();}
            cancelled.check();synchronized(state) {
                cancelled.check();File destination=directory(manifest.pair),backup=new File(root,"."+manifest.pair+"-"+UUID.randomUUID()+".old");
                boolean replacing=destination.exists();if(replacing&&!destination.renameTo(backup))throw new IOException("Cannot replace model directory");
                if(!stage.renameTo(destination)){if(replacing&&!backup.renameTo(destination))throw new IOException("Cannot restore previous model revision");throw new IOException("Cannot finish model install");}
                remove(backup);return destination;
            }
        } finally {
            synchronized (state) {
                remove(stage);
                state.activeStages.remove(stage);
            }
            cancelled.abortWith(null);
        }
    }
    public void delete(String pair)throws IOException {synchronized(state){if(!remove(directory(pair)))throw new IOException("Cannot delete model files");}}
    private static boolean remove(File file){boolean ok=true;File[] children=file.listFiles();if(children!=null)for(File child:children)ok=remove(child)&&ok;return (!file.exists()||file.delete())&&ok;}
}
