// Deterministic records used only by the isolated search tests.
export function searchSnapshot(id = 'search-qa', hostId = 'local', computer = '甲') {
  return { thread: { id, hostId, title: '搜索与历史阅读验证', status: 'idle', archived: id === 'archived' },
    source: 'desktop-live', streamId: `${computer}:${hostId}:${id}`, revision: 1, historyComplete: id !== 'partial', requests: [], artifacts: [],
    messages: Array.from({ length: 164 }, (_, order) => ({ id: `m${order}`, key: `t:m${order}`, turnId: 't', order,
      role: order === 3 ? 'user' : order >= 26 && order <= 30 ? 'tool' : 'assistant',
      type: order === 3 ? 'userMessage' : order >= 26 && order <= 30 ? 'commandExecution' : 'agentMessage', title: order === 28 ? '编译检查输出' : undefined,
      text: order === 3 ? `旧消息：蓝鲸方案已经确认。电脑${computer}专属内容。` : order === 4 && id === 'archived' ? '归档证据：这里依然可以搜索。'
        : order === 25 ? '```text\n' + '保留原始缩进与上下文。\n'.repeat(500) + '  深处关键词 🦊 [a+b].*\n' + '后续代码\n'.repeat(20) + '```'
        : order === 28 ? '执行完成，请查看完整输出。' : `历史记录 ${order}：正文要可以从前往后连续阅读。`,
      ...(order === 28 ? { detail: '检查输出\n'.repeat(1100) + '工具深层证据：所有原始结果仍然存在。' } : {}) })) };
}
