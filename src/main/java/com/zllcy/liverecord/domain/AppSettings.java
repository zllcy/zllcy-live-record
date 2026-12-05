package com.zllcy.liverecord.domain;

/**
 * 可在页面上修改的运行时设置，持久化在数据 JSON 文件中。
 */
public class AppSettings {

    private OutputFormat outputFormat = OutputFormat.AUTO;

    /** 留空时使用默认文件名模板。 */
    private String fileNameTemplate = "";

    /** 留空时回退到环境变量 BILI_COOKIE。 */
    private String bilibiliCookie = "";

    /** 留空时回退到环境变量 DOUYIN_COOKIE，或自动获取 ttwid。 */
    private String douyinCookie = "";

    public AppSettings() {
    }

    public AppSettings(OutputFormat outputFormat, String fileNameTemplate,
                       String bilibiliCookie, String douyinCookie) {
        this.outputFormat = outputFormat == null ? OutputFormat.AUTO : outputFormat;
        this.fileNameTemplate = fileNameTemplate == null ? "" : fileNameTemplate;
        this.bilibiliCookie = bilibiliCookie == null ? "" : bilibiliCookie;
        this.douyinCookie = douyinCookie == null ? "" : douyinCookie;
    }

    public AppSettings copy() {
        return new AppSettings(outputFormat, fileNameTemplate, bilibiliCookie, douyinCookie);
    }

    public OutputFormat getOutputFormat() {
        return outputFormat;
    }

    public void setOutputFormat(OutputFormat outputFormat) {
        this.outputFormat = outputFormat == null ? OutputFormat.AUTO : outputFormat;
    }

    public String getFileNameTemplate() {
        return fileNameTemplate;
    }

    public void setFileNameTemplate(String fileNameTemplate) {
        this.fileNameTemplate = fileNameTemplate == null ? "" : fileNameTemplate;
    }

    public String getBilibiliCookie() {
        return bilibiliCookie;
    }

    public void setBilibiliCookie(String bilibiliCookie) {
        this.bilibiliCookie = bilibiliCookie == null ? "" : bilibiliCookie;
    }

    public String getDouyinCookie() {
        return douyinCookie;
    }

    public void setDouyinCookie(String douyinCookie) {
        this.douyinCookie = douyinCookie == null ? "" : douyinCookie;
    }
}
