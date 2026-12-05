package com.zllcy.liverecord.service;

import com.zllcy.liverecord.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * 定位并探测 ffmpeg 是否可用，结果短暂缓存（安装后无需重启服务）。
 */
@Service
public class FfmpegService {

    private static final Logger log = LoggerFactory.getLogger(FfmpegService.class);
    private static final long CACHE_SECONDS = 60;

    private final AppProperties props;

    private volatile Snapshot snapshot;
    private volatile Instant checkedAt;

    public FfmpegService(AppProperties props) {
        this.props = props;
    }

    public Snapshot check() {
        return check(false);
    }

    public synchronized Snapshot check(boolean force) {
        Instant now = Instant.now();
        if (!force && snapshot != null && checkedAt != null
                && checkedAt.plusSeconds(CACHE_SECONDS).isAfter(now)) {
            return snapshot;
        }
        Snapshot previous = snapshot;
        Snapshot current = probe(resolveExecutable());
        snapshot = current;
        checkedAt = now;
        if (previous == null || previous.available() != current.available()) {
            if (current.available()) {
                log.info("ffmpeg 可用: {}", current.version());
            } else {
                log.warn("ffmpeg 不可用: {}", current.error());
            }
        }
        return current;
    }

    private String resolveExecutable() {
        String configured = props.getFfmpegPath();
        if (configured == null || configured.isBlank()) {
            return "ffmpeg";
        }
        try {
            Path path = Path.of(configured);
            if (Files.isDirectory(path)) {
                for (String name : new String[]{"ffmpeg.exe", "ffmpeg"}) {
                    Path candidate = path.resolve(name);
                    if (Files.isRegularFile(candidate)) {
                        return candidate.toAbsolutePath().toString();
                    }
                }
            }
        } catch (Exception ignored) {
            // 路径非法时直接交给 ProcessBuilder 报错
        }
        return configured.trim();
    }

    private Snapshot probe(String executable) {
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(executable, "-version");
            builder.redirectErrorStream(true);
            process = builder.start();
            Process running = process;
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            Thread reader = Thread.ofVirtual().start(() -> {
                try (InputStream input = running.getInputStream()) {
                    input.transferTo(buffer);
                } catch (IOException ignored) {
                    // 进程结束时管道可能已关闭
                }
            });

            boolean finished = process.waitFor(10, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return new Snapshot(executable, false, null, "ffmpeg 检测超时");
            }
            reader.join(2000);
            String output = buffer.toString(StandardCharsets.UTF_8);
            String firstLine = output.lines()
                    .filter(line -> !line.isBlank())
                    .findFirst()
                    .orElse("");
            if (process.exitValue() != 0) {
                return new Snapshot(executable, false, null,
                        "ffmpeg 无法正常运行 (exit " + process.exitValue() + "): " + firstLine);
            }
            if (!firstLine.toLowerCase(Locale.ROOT).contains("ffmpeg version")) {
                return new Snapshot(executable, false, null, "无法确认 ffmpeg 版本: " + firstLine);
            }
            return new Snapshot(executable, true, firstLine, null);
        } catch (IOException e) {
            return new Snapshot(executable, false, null,
                    "未找到或无法启动 ffmpeg (" + executable + "): " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            return new Snapshot(executable, false, null, "ffmpeg 检测被中断");
        }
    }

    public record Snapshot(String executable, boolean available, String version, String error) {
    }
}
