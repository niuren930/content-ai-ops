package com.contentaiops.starter;

import com.contentaiops.platform.ContentAiOpsApplication;
import com.contentaiops.platform.infrastructure.extension.RuleRegistry;
import com.contentaiops.sdk.IndustryModule;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import org.springframework.boot.SpringApplication;
import org.springframework.context.support.GenericApplicationContext;

/** 行业装配的唯一启动入口，先校验显式传入的受信模块，再启动宿主与数据库。 */
public final class PlatformStarter {
    /** 只提供静态入口。 */
    private PlatformStarter() {}
    /** 模块摘要针对实际装入的普通 JAR，命令行不能选择提供者。 */
    public static void run(String[] args, IndustryModule... modules) throws Exception {
        var assembly = new LinkedHashMap<IndustryModule, String>();
        for (var module : modules) {
            var source = Path.of(module.getClass()
                    .getProtectionDomain()
                    .getCodeSource()
                    .getLocation()
                    .toURI());
            var digest = MessageDigest.getInstance("SHA-256");
            try (var stream = new DigestInputStream(Files.newInputStream(source), digest)) {
                stream.transferTo(OutputStream.nullOutputStream());
            }
            if (assembly.putIfAbsent(module, HexFormat.of().formatHex(digest.digest())) != null)
                throw new IllegalArgumentException("EXT_CONFLICT 模块重复");
        }
        var registry = new RuleRegistry(assembly);
        var app = new SpringApplication(ContentAiOpsApplication.class);
        app.addInitializers(ctx -> ((GenericApplicationContext) ctx)
                .registerBean("assembledIndustryRules", RuleRegistry.class, () -> registry));
        app.run(args);
    }
}
