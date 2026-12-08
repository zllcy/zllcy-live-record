package com.zllcy.liverecord.domain;

import java.time.Instant;

/**
 * 一次录制产生的文件记录。
 */
public class RecordFile {

    private Long id;

    /** 所属任务 id，任务删除后仍保留文件记录。 */
    private Long taskId;

    private Platform platform;

    private String roomId;

    private String streamerName;

    private String roomTitle;

    private String fileName;

    /** 相对于录制根目录的路径，使用 / 分隔。 */
    private String relativePath;

    /**
     * MP4 输出时，先按直播流原始封装录制的临时文件路径；
     * 转封装完成后清空。普通 FLV / TS 录制始终为 null。
     */
    private String intermediatePath;

    private long fileSize;

    private Instant startedAt;

    private Instant endedAt;

    private Long durationSeconds;

    private RecordStatus status;

    private String errorMessage;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTaskId() {
        return taskId;
    }

    public void setTaskId(Long taskId) {
        this.taskId = taskId;
    }

    public Platform getPlatform() {
        return platform;
    }

    public void setPlatform(Platform platform) {
        this.platform = platform;
    }

    public String getRoomId() {
        return roomId;
    }

    public void setRoomId(String roomId) {
        this.roomId = roomId;
    }

    public String getStreamerName() {
        return streamerName;
    }

    public void setStreamerName(String streamerName) {
        this.streamerName = streamerName;
    }

    public String getRoomTitle() {
        return roomTitle;
    }

    public void setRoomTitle(String roomTitle) {
        this.roomTitle = roomTitle;
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public String getRelativePath() {
        return relativePath;
    }

    public void setRelativePath(String relativePath) {
        this.relativePath = relativePath;
    }

    public String getIntermediatePath() {
        return intermediatePath;
    }

    public void setIntermediatePath(String intermediatePath) {
        this.intermediatePath = intermediatePath;
    }

    public long getFileSize() {
        return fileSize;
    }

    public void setFileSize(long fileSize) {
        this.fileSize = fileSize;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getEndedAt() {
        return endedAt;
    }

    public void setEndedAt(Instant endedAt) {
        this.endedAt = endedAt;
    }

    public Long getDurationSeconds() {
        return durationSeconds;
    }

    public void setDurationSeconds(Long durationSeconds) {
        this.durationSeconds = durationSeconds;
    }

    public RecordStatus getStatus() {
        return status;
    }

    public void setStatus(RecordStatus status) {
        this.status = status;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }
}
