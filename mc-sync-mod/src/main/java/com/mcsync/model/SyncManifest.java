package com.mcsync.model;

import java.util.ArrayList;
import java.util.List;

public class SyncManifest {
    public int schemaVersion = 1;
    public String mcVersion;
    public String loaderType = "fabric";
    public String loaderVersion;
    public String createdAt;
    public int fileCount;
    public long totalBytes;
    public List<String> includedDirs = new ArrayList<>();
    public List<String> files = new ArrayList<>();
}
