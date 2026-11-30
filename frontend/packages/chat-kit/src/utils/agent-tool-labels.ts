/**
 * 工具名 → 文案键。
 *
 * 单独成模块：访客语言包（apps/widget）缺这些键时不会有编译错误，只会在运行时回落成
 * 原始键名，需要一条能直接导入本表的守卫测试来兜住。
 */
export const TOOL_NAME_KEYS: Record<string, string> = {
  discover_mcp_tools: 'agentStream.mcp.discoverTools',
  call_mcp_tool: 'agentStream.mcp.callTool',
  search_knowledge: 'agentStream.tools.searchKnowledge',
  knowledge_search: 'agentStream.tools.searchKnowledge',
  grep_chunks: 'agentStream.tools.grepChunks',
  web_search: 'agentStream.tools.webSearch',
  web_fetch: 'agentStream.tools.webFetch',
  get_document_info: 'agentStream.tools.getDocumentInfo',
  list_knowledge_chunks: 'agentStream.tools.listKnowledgeChunks',
  get_related_documents: 'agentStream.tools.getRelatedDocuments',
  get_document_content: 'agentStream.tools.getDocumentContent',
  wiki_search: 'agentEditor.tools.wikiSearch',
  wiki_read_page: 'agentEditor.tools.wikiReadPage',
  wiki_read_source_doc: 'agentStream.tools.wikiReadSourceDoc',
  wiki_flag_issue: 'agentEditor.tools.wikiFlagIssue',
  wiki_write_page: 'agentEditor.tools.wikiWritePage',
  wiki_replace_text: 'agentEditor.tools.wikiReplaceText',
  wiki_rename_page: 'agentEditor.tools.wikiRenamePage',
  wiki_delete_page: 'agentEditor.tools.wikiDeletePage',
  wiki_read_issue: 'agentEditor.tools.wikiReadIssue',
  wiki_update_issue: 'agentEditor.tools.wikiUpdateIssue',
  todo_write: 'agentStream.tools.todoWrite',
  knowledge_graph_extract: 'agentStream.tools.knowledgeGraphExtract',
  thinking: 'agentStream.tools.thinking',
  attachment_parsing: 'agentStream.tools.attachmentParsing',
  image_analysis: 'agentStream.tools.imageAnalysis',
  query_understand: 'agentStream.tools.queryUnderstand',
  query_knowledge_graph: 'agentStream.tools.queryKnowledgeGraph',
  read_file: 'agentStream.tools.readFile',
  data_analysis: 'agentStream.tools.dataAnalysis',
  data_schema: 'agentStream.tools.dataSchema',
  database_query: 'agentStream.tools.databaseQuery',
}
