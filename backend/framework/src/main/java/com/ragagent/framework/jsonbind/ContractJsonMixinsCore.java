package com.ragagent.framework.jsonbind;

import com.fasterxml.jackson.annotation.JsonInclude;


/**
 * 非事件面契约载荷的 Jackson mixin（error/model/retrieval/tenant/tool/vectorstore/wiki）。
 *
 * <p>为什么独立成文件：契约面（各模块 {@code api/}）要求<b>纯 JDK</b>——载荷类的线格式由
 * 这里的 mixin 承载（Jackson 只在读写时把注解套上去），契约类本身零框架引用。</p>
 */
public final class ContractJsonMixinsCore {

    private ContractJsonMixinsCore() {
    }

    /** AppError 的 mixin（注解逐条对位，保持线格式稳定）。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public abstract static class AppErrorMixin {
    }

    /** SearchParams 的 mixin（注解逐条对位，保持线格式稳定）。 */


    /** WebSearchConfig 的 mixin（注解逐条对位，保持线格式稳定）。 */


    /** ConnectionConfig 的 mixin（注解逐条对位，保持线格式稳定）。 */


    /** IndexConfig 的 mixin（注解逐条对位，保持线格式稳定）。 */


    /** ExtractedItem 的 mixin（注解逐条对位，保持线格式稳定）。 */


    /** SlugUpdate 的 mixin（注解逐条对位，保持线格式稳定）。 */



    /** 解析引擎配置段（ParserEngineConfig）线格式（去框架化契约类的注解载体）。 */


}
