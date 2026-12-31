package com.contractbuilder.core;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.CRC32;

/** Extract Java source only into a disposable private workspace. Never creates file/archive symlinks. */
public final class RepositoryArchive implements AutoCloseable {
    private static final int MAX_ENTRIES=50_000, MAX_JAVA_FILES=10_000;
    private static final long MAX_TOTAL_BYTES=150_000_000L, MAX_JAVA_BYTES=100_000_000L, MAX_FILE_BYTES=2_000_000L;
    private final Path workspaceRoot,root;
    private RepositoryArchive(Path workspaceRoot) {this.workspaceRoot=workspaceRoot;this.root=workspaceRoot.resolve("source");}
    public Path root() {return root;}

    public static RepositoryArchive open(byte[] archive,String modulePath) throws IOException {
        if(archive==null||archive.length==0) throw new IOException("GitHub returned an empty archive.");
        if(archive.length>40_000_000) throw new IOException("Repository archive exceeds the 40 MB compressed limit.");
        String module=GitHubCoordinates.normalizeModule(modulePath);
        Path temp=Files.createTempDirectory("contract-github-");
        RepositoryArchive workspace=new RepositoryArchive(temp);
        try {
            Files.createDirectory(workspace.root);
            Path zip=temp.resolve("archive.zip");
            Files.write(zip,archive,StandardOpenOption.CREATE_NEW);
            extract(zip,workspace.root,module);
            Files.delete(zip);
            return workspace;
        } catch(IOException|RuntimeException e) {
            try {workspace.close();} catch(IOException cleanup) {e.addSuppressed(cleanup);}
            throw e;
        }
    }

    private static void extract(Path source,Path dest,String module) throws IOException {
        int entries=0,javaFiles=0;
        long totalBytes=0,javaBytes=0;
        String archiveRoot=null;
        Set<String> paths=new HashSet<>();
        byte[] buffer=new byte[8192];
        // ZipFile requires a readable central directory, unlike streaming local-header-only extraction.
        try(ZipFile zip=new ZipFile(source.toFile())) {
            if(zip.size()>MAX_ENTRIES)throw new IOException("Repository archive exceeds 50,000 entries.");
            var all=zip.entries();
            while(all.hasMoreElements()) {
                ZipEntry entry=all.nextElement();
                if(++entries>MAX_ENTRIES) throw new IOException("Repository archive exceeds 50,000 entries; use a smaller repository.");
                String name=entry.getName();
                if(name==null||name.length()>1200||name.startsWith("/")||name.indexOf('\\')>=0)
                    throw new IOException("Unsafe repository archive entry; scan blocked.");
                if(name.endsWith("/")) name=name.substring(0,name.length()-1);
                String[] split=name.split("/",-1);
                for(String part:split) if(!GitHubCoordinates.safeSegment(part))
                    throw new IOException("Unsafe repository archive entry; scan blocked.");
                if(archiveRoot==null) archiveRoot=split[0];
                if(!archiveRoot.equals(split[0])) throw new IOException("Unexpected repository archive layout; scan blocked.");
                if(split.length==1&&!entry.isDirectory()) throw new IOException("Unexpected repository archive layout; scan blocked.");
                String relative=split.length==1?"":String.join("/",Arrays.copyOfRange(split,1,split.length));
                String scoped=module.isEmpty()?relative:relative.startsWith(module+"/")?relative.substring(module.length()+1):"";
                boolean selected=!entry.isDirectory()&&!scoped.isEmpty()&&scoped.endsWith(".java");
                Path file=null;
                if(selected) {
                    if(scoped.split("/").length>45||++javaFiles>MAX_JAVA_FILES) throw new IOException("Java archive scan limits exceeded.");
                    // Case-insensitive collision guard for Windows and case-insensitive filesystems.
                    if(!paths.add(scoped.toLowerCase(Locale.ROOT))) throw new IOException("Duplicate Java archive path; scan blocked.");
                    file=dest.resolve(scoped).normalize();
                    if(!file.startsWith(dest)||file.equals(dest)) throw new IOException("Unsafe archive path; scan blocked.");
                    Files.createDirectories(file.getParent());
                }
                // Drain even unselected entries with size accounting and verify CRC and size.
                long size=0;CRC32 crc=new CRC32();
                if(entry.getSize()<0||entry.getSize()>MAX_TOTAL_BYTES-totalBytes)throw new IOException("Expanded archive exceeds 150 MB or has an invalid entry size.");
                try(InputStream in=zip.getInputStream(entry);
                    OutputStream out=selected?Files.newOutputStream(file,StandardOpenOption.CREATE_NEW):OutputStream.nullOutputStream()) {
                    int n;
                    while((n=in.read(buffer))!=-1) {
                        crc.update(buffer,0,n);
                        totalBytes+=n;size+=n;
                        if(totalBytes>MAX_TOTAL_BYTES) throw new IOException("Expanded archive exceeds 150 MB; use a smaller repository.");
                        if(selected) {
                            javaBytes+=n;
                            if(size>MAX_FILE_BYTES||javaBytes>MAX_JAVA_BYTES) throw new IOException("Java archive source exceeds scan size limits.");
                            out.write(buffer,0,n);
                        }
                    }
                }
                if(size!=entry.getSize()||crc.getValue()!=entry.getCrc())throw new IOException("Incomplete or corrupted repository archive; previous contract retained.");
            }
        } catch(InvalidPathException e) {throw new IOException("Invalid repository archive path; scan blocked.");}
        if(javaFiles==0) throw new IOException("No Java sources found in the selected repository/subdirectory. Check the branch and module path.");
    }

    @Override public void close() throws IOException {
        if(!Files.exists(workspaceRoot,LinkOption.NOFOLLOW_LINKS)) return;
        // Close directory streams before deleting, including on Windows.
        try {
            List<Path> paths;
            try(var entries=Files.walk(workspaceRoot)){paths=entries.sorted(Comparator.reverseOrder()).toList();}
            for(Path path:paths)Files.deleteIfExists(path);
        } catch(IOException e) {throw new IOException("Temporary repository workspace could not be fully removed; check local temporary directory.",e);}
    }
}
