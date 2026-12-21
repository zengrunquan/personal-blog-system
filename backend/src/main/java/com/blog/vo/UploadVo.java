package com.blog.vo;

/**
 * 媒体文件上传结果视图对象。
 */
public class UploadVo {

    private String storedName;
    private String originalName;
    private String url;
    private String contentType;
    private long size;

    public UploadVo() {
    }

    public UploadVo(String storedName, String originalName, String url, String contentType, long size) {
        this.storedName = storedName;
        this.originalName = originalName;
        this.url = url;
        this.contentType = contentType;
        this.size = size;
    }

    public String getStoredName() {
        return storedName;
    }

    public void setStoredName(String storedName) {
        this.storedName = storedName;
    }

    public String getOriginalName() {
        return originalName;
    }

    public void setOriginalName(String originalName) {
        this.originalName = originalName;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public String getContentType() {
        return contentType;
    }

    public void setContentType(String contentType) {
        this.contentType = contentType;
    }

    public long getSize() {
        return size;
    }

    public void setSize(long size) {
        this.size = size;
    }
}
