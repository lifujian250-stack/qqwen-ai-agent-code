<script setup>
import {nextTick, ref, watch} from 'vue'
import {marked} from 'marked'
import {useAgentStream} from './composables/useAgentStream'

const userInput = ref('')
const sessionId = ref('session-' + Date.now())
const messagesEnd = ref(null)

const {messages, isRunning, start, stop, clear} = useAgentStream()

function submit() {
  if (!userInput.value.trim() || isRunning.value) return
  sessionId.value = 'session-' + Date.now()
  start(sessionId.value, userInput.value)
  userInput.value = ''
}

function onKeydown(e) {
  if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') submit()
}

watch(messages, () => {
  nextTick(() => {
    messagesEnd.value?.scrollIntoView({behavior: 'smooth'})
    document.querySelectorAll('.think-content').forEach(el => { el.scrollTop = el.scrollHeight })
  })
}, {deep: true})
</script>

<template>
  <div class="layout">
    <div class="header">
      <h1>ManusAgent</h1>
      <p class="subtitle">AI 智能任务助手</p>
      <button class="btn-clear" v-if="messages.length" @click="clear">清空</button>
    </div>

    <div class="messages">
      <template v-for="(msg, i) in messages" :key="i">

        <!-- 用户消息 -->
        <div v-if="msg.type === 'user'" class="card card-user">
          {{ msg.content }}
        </div>

        <!-- 思考+回答卡片 -->
        <div v-else-if="msg.type === 'think'" class="card card-think">
          <details open>
            <summary class="think-summary">思考中...</summary>
            <pre class="think-content">{{ msg.content.thinking }}</pre>
          </details>
          <div v-if="msg.content.answer">
            <div class="answer-label">
              <span class="dot" :class="isRunning && i === messages.length - 1 ? 'running' : 'done'"></span>
              回答
            </div>
            <div class="markdown-body" v-html="marked(msg.content.answer)"></div>
            <span class="cursor" v-if="isRunning && i === messages.length - 1">▋</span>
          </div>
        </div>

        <!-- 工具调用卡片 -->
        <div v-else-if="msg.type === 'tool'" class="card card-tool" :class="msg.content.status">
          <div class="tool-name">
            <span>⚙</span>
            {{ msg.content.name }}
            <span class="tool-status">{{ msg.content.status === 'running' ? '执行中...' : '完成' }}</span>
          </div>
          <div class="tool-meta" v-if="msg.content.args">参数: {{ msg.content.args }}</div>
          <div class="tool-meta result" v-if="msg.content.result">
            结果: {{ msg.content.result.length > 200 ? msg.content.result.slice(0, 200) + '...' : msg.content.result }}
          </div>
        </div>

        <!-- 最终回答 -->
        <div v-else-if="msg.type === 'final'" class="card card-answer">
          <div class="answer-label">
            <span class="dot done"></span>
            最终回答
          </div>
          <div class="markdown-body" v-html="marked(msg.content)"></div>
        </div>

        <!-- 错误 -->
        <div v-else-if="msg.type === 'error'" class="card card-error">
          ⚠ {{ msg.content }}
        </div>

      </template>

      <!-- 空状态 -->
      <div class="empty-state" v-if="!messages.length">
        <div class="empty-icon">🤖</div>
        <p>输入任务，Agent 会自动思考并调用工具完成它</p>
        <p class="hint">例如：计算 (100+200)*3 等于多少</p>
      </div>

      <div ref="messagesEnd"></div>
    </div>

    <div class="input-area">
      <textarea
          v-model="userInput"
          placeholder="输入你的任务... (Ctrl+Enter 发送)"
          :disabled="isRunning"
          @keydown="onKeydown"
          rows="3"
      ></textarea>
      <div class="input-actions">
        <button class="btn-stop" v-if="isRunning" @click="stop">停止</button>
        <button class="btn-send" v-else @click="submit" :disabled="!userInput.trim()">发送</button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.layout {
  display: flex;
  flex-direction: column;
  height: 100vh;
  background: #0f1117;
  color: #e0e0e0;
  padding: 0 24px 24px;
}

.header {
  text-align: center;
  padding: 20px 0 12px;
  position: relative;
}

.header h1 {
  font-size: 26px;
  font-weight: 700;
  color: #fff;
}

.subtitle {
  font-size: 13px;
  color: #555;
  margin-top: 4px;
}

.btn-clear {
  position: absolute;
  right: 0;
  top: 20px;
  background: none;
  border: 1px solid #2a2d3a;
  color: #666;
  border-radius: 6px;
  padding: 4px 12px;
  font-size: 12px;
  cursor: pointer;
}

.btn-clear:hover {
  color: #999;
  border-color: #444;
}

.messages {
  flex: 1;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 8px 0;
}

.card {
  border-radius: 10px;
  padding: 12px 16px;
  font-size: 14px;
  line-height: 1.6;
}

.card-user {
  background: #1e2a3a;
  border: 1px solid #2a3d5a;
  align-self: flex-end;
  max-width: 75%;
  color: #c8d8f0;
}

.card-reasoning {
  background: #13151f;
  border: 1px solid #2a2d3a;
  font-size: 12px;
  color: #555;
}

.card-reasoning summary {
  cursor: pointer;
  color: #666;
  user-select: none;
  list-style: none;
}

.card-reasoning summary::before {
  content: '▶ ';
}

.card-reasoning[open] summary::before {
  content: '▼ ';
}

.card-reasoning pre {
  margin-top: 8px;
  white-space: pre-wrap;
  word-break: break-word;
  color: #555;
  font-size: 11px;
  max-height: 300px;
  overflow-y: auto;
}

.card-think {
  background: #13151f;
  border: 1px solid #2a2d3a;
}
.think-summary {
  font-size: 12px;
  color: #666;
  cursor: pointer;
  user-select: none;
  list-style: none;
}
.think-summary::before { content: '▶ '; }
details[open] .think-summary::before { content: '▼ '; }
.think-content {
  font-size: 11px;
  color: #555;
  white-space: pre-wrap;
  word-break: break-word;
  max-height: 200px;
  overflow-y: auto;
  margin-top: 6px;
}

.card-tool {
  background: #1a1d2e;
  border: 1px solid #2a2d3a;
  font-size: 12px;
}

.card-tool.running {
  border-color: #4a6fa5;
}

.card-tool.done {
  border-color: #2d5a3d;
}

.tool-name {
  display: flex;
  align-items: center;
  gap: 6px;
  font-weight: 600;
  color: #a0b4d6;
}

.tool-status {
  margin-left: auto;
  font-size: 11px;
  color: #666;
}

.card-tool.running .tool-status {
  color: #4a9eff;
}

.card-tool.done .tool-status {
  color: #4caf50;
}

.tool-meta {
  color: #666;
  font-size: 11px;
  margin-top: 4px;
  word-break: break-all;
}

.tool-meta.result {
  color: #4caf50;
}

.card-answer {
  background: #13151f;
  border: 1px solid #2a2d3a;
}

.answer-label {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: #666;
  margin-bottom: 10px;
}

.card-error {
  background: #2d1515;
  border: 1px solid #5a2020;
  color: #ff6b6b;
}

.card-generic {
  background: #13151f;
  border: 1px solid #2a2d3a;
}
.generic-label {
  font-size: 11px;
  color: #555;
  text-transform: uppercase;
  margin-bottom: 6px;
}
.generic-content {
  font-size: 12px;
  color: #888;
  white-space: pre-wrap;
  word-break: break-word;
  max-height: 300px;
  overflow-y: auto;
}

.dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  display: inline-block;
}

.dot.running {
  background: #4a9eff;
  animation: pulse 1s infinite;
}

.dot.done {
  background: #4caf50;
}

@keyframes pulse {
  0%, 100% {
    opacity: 1;
  }
  50% {
    opacity: 0.3;
  }
}

.cursor {
  display: inline-block;
  color: #4a9eff;
  animation: blink 1s step-end infinite;
  margin-left: 2px;
}

@keyframes blink {
  50% {
    opacity: 0;
  }
}

.markdown-body {
  font-size: 14px;
  line-height: 1.7;
  color: #d0d0d0;
}

.markdown-body :deep(h1), .markdown-body :deep(h2), .markdown-body :deep(h3) {
  color: #fff;
  margin: 14px 0 6px;
}

.markdown-body :deep(p) {
  margin: 6px 0;
}

.markdown-body :deep(code) {
  background: #1e2030;
  padding: 2px 6px;
  border-radius: 4px;
  font-size: 13px;
  color: #a0c4ff;
}

.markdown-body :deep(pre) {
  background: #1e2030;
  padding: 12px;
  border-radius: 8px;
  overflow-x: auto;
  margin: 8px 0;
}

.markdown-body :deep(ul), .markdown-body :deep(ol) {
  padding-left: 20px;
}

.markdown-body :deep(li) {
  margin: 4px 0;
}

.empty-state {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 12px;
  color: #444;
}

.empty-icon {
  font-size: 48px;
}

.empty-state p {
  font-size: 14px;
}

.hint {
  font-size: 12px;
  color: #333;
}

.input-area {
  display: flex;
  gap: 12px;
  align-items: flex-end;
  padding-top: 12px;
  border-top: 1px solid #2a2d3a;
}

textarea {
  flex: 1;
  background: #13151f;
  border: 1px solid #2a2d3a;
  border-radius: 10px;
  padding: 12px 16px;
  color: #e0e0e0;
  font-size: 14px;
  resize: none;
  outline: none;
  font-family: inherit;
  line-height: 1.5;
  transition: border-color 0.2s;
}

textarea:focus {
  border-color: #4a6fa5;
}

textarea:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.btn-send, .btn-stop {
  padding: 10px 24px;
  border-radius: 8px;
  border: none;
  font-size: 14px;
  font-weight: 600;
  cursor: pointer;
  transition: opacity 0.2s;
  white-space: nowrap;
}

.btn-send {
  background: #4a6fa5;
  color: #fff;
}

.btn-send:hover:not(:disabled) {
  opacity: 0.85;
}

.btn-send:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.btn-stop {
  background: #5a2020;
  color: #ff6b6b;
}

.btn-stop:hover {
  opacity: 0.85;
}
</style>
