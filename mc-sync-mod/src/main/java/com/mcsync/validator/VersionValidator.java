package com.mcsync.validator;

import com.mcsync.model.SyncManifest;
import com.mcsync.scanner.InstanceScanner;

public class VersionValidator {

    public record ValidationResult(boolean valid, String reason) {}

    public static ValidationResult validate(SyncManifest manifest, InstanceScanner.InstanceInfo current) {
        if (manifest == null) {
            return new ValidationResult(false, "迁移包缺少 mc-sync-manifest.json 元信息");
        }
        if (manifest.mcVersion == null || !manifest.mcVersion.equals(current.mcVersion())) {
            return new ValidationResult(
                    false,
                    "不适配的版本！配置版本为 " + manifest.mcVersion + " 当前版本为 " + current.mcVersion()
            );
        }
        if (manifest.loaderType == null || !manifest.loaderType.equalsIgnoreCase(current.loaderType())) {
            return new ValidationResult(
                    false,
                    "不适配的加载器！配置为 " + manifest.loaderType + " 当前为 " + current.loaderType()
            );
        }
        return new ValidationResult(true, "版本校验通过");
    }
}
