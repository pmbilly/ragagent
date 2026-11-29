package com.ragagent.agentengine.api;


/** QA 请求体里的附件上传（base64 + 文件元信息）。 */
public class AttachmentUpload {
    public String data = "";
    public String fileName = "";
    public long fileSize;
}
