package com.contractbuilder.core;

import java.io.IOException;
import java.nio.file.*;

/** Shared containment check for typed and desktop-selected local directories. */
public final class LocalFolders {
    private LocalFolders() {}
    public static Path canonicalDirectory(String path,String allowedRoot)throws IOException {
        if(path==null||path.isBlank())throw new IllegalArgumentException("Local project directory is required.");
        Path real=Path.of(path.strip()).toRealPath();
        if(!Files.isDirectory(real))throw new IllegalArgumentException("Project path must be a directory.");
        if(allowedRoot!=null&&!allowedRoot.isBlank()&&!real.startsWith(Path.of(allowedRoot).toRealPath()))
            throw new IllegalArgumentException("Project path is outside the configured allowed root.");
        return real;
    }
}
