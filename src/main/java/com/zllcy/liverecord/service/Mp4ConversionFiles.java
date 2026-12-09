package com.zllcy.liverecord.service;

import java.nio.file.Path;

/**
 * MP4 转换使用的文件命名约定。录制时先写原始封装文件，并创建
 * {@code <base>.mp4.pending} 标记；转换先写 {@code <base>.mp4.part}，
 * 成功后再原子替换为最终的 {@code <base>.mp4}。
 */
final class Mp4ConversionFiles {

    static final String MARKER_SUFFIX = ".mp4.pending";
    static final String TEMP_SUFFIX = ".mp4.part";
    private static final String MP4_SUFFIX = ".mp4";

    private Mp4ConversionFiles() {
    }

    /** 媒体文件（.flv / .ts / .mp4）对应的转换标记，同一 base 的不同封装共用一个标记。 */
    static Path markerFor(Path mediaPath) {
        return mediaPath.resolveSibling(baseName(mediaPath) + MARKER_SUFFIX);
    }

    /** 由 {@code <base>.mp4.pending} 得到最终文件 {@code <base>.mp4}。 */
    static Path targetForMarker(Path marker) {
        String name = marker.getFileName().toString();
        if (!name.endsWith(MARKER_SUFFIX)) {
            throw new IllegalArgumentException("不是 MP4 转换标记: " + marker);
        }
        String targetName = name.substring(0, name.length() - MARKER_SUFFIX.length()) + MP4_SUFFIX;
        return marker.resolveSibling(targetName);
    }

    static Path tempFor(Path target) {
        // foo.mp4 -> foo.mp4.part，不替换扩展名
        return target.resolveSibling(target.getFileName() + ".part");
    }

    /** 去掉最后一个扩展名：foo.flv / foo.mp4 / foo.mp4.pending 的 base 都是 foo。 */
    static String baseName(Path mediaPath) {
        String name = mediaPath.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
}
