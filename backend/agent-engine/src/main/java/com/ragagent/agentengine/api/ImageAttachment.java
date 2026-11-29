package com.ragagent.agentengine.api;


/** QA 请求体里的图片附件（base64 data URI）。 */
public class ImageAttachment {
    /** base64 data URI from frontend (data:image/png;base64,...) */
    public String data = "";
    public String url = "";
    public String caption = "";
}
