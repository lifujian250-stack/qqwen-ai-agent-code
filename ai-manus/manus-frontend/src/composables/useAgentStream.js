import { ref } from 'vue'

export function useAgentStream() {
    const messages = ref([])
    const isRunning = ref(false)

    let eventSource = null
    let currentThinkIdx = -1
    let currentToolIdx = -1

    function pushCard(type, content) {
        messages.value.push({ type, content })
        return messages.value.length - 1
    }

    function start(sessionId, userInput) {
        isRunning.value = true
        currentThinkIdx = -1
        currentToolIdx = -1
        pushCard('user', userInput)

        if (eventSource) eventSource.close()

        const url = `/api/agent/stream?sessionId=${encodeURIComponent(sessionId)}&input=${encodeURIComponent(userInput)}`
        eventSource = new EventSource(url)
        eventSource.onmessage = (e) => handleEvent(JSON.parse(e.data))
        eventSource.onerror = () => {
            if (isRunning.value) pushCard('error', 'SSE 连接中断')
            isRunning.value = false
            eventSource.close()
        }
    }

    function handleEvent(data) {
        const { type, content, metadata } = data

        switch (type) {
            case 'AGENT_START':
                break

            case 'THINKING':
                currentThinkIdx = pushCard('think', { thinking: content || '', answer: '' })
                currentToolIdx = -1
                break

            case 'REASONING':
                if (currentThinkIdx >= 0)
                    messages.value[currentThinkIdx].content.thinking += content
                break

            case 'TOKEN':
                if (currentThinkIdx < 0)
                    currentThinkIdx = pushCard('think', { thinking: '', answer: '' })
                messages.value[currentThinkIdx].content.answer += content
                break

            case 'TOOL_CALLING':
                currentToolIdx = pushCard('tool', {
                    name: content,
                    args: metadata?.args || '',
                    result: null,
                    status: 'running'
                })
                currentThinkIdx = -1
                break

            case 'TOOL_RESULT':
                if (currentToolIdx >= 0) {
                    messages.value[currentToolIdx].content.result = content
                    messages.value[currentToolIdx].content.status = 'done'
                }
                break

            case 'AGENT_DONE':
                if (content) pushCard('final', content)
                isRunning.value = false
                eventSource.close()
                break

            case 'ERROR':
                pushCard('error', content)
                isRunning.value = false
                eventSource.close()
                break
        }
    }

    function stop() {
        if (eventSource) eventSource.close()
        isRunning.value = false
    }

    function clear() {
        messages.value = []
        currentThinkIdx = -1
        currentToolIdx = -1
    }

    return { messages, isRunning, start, stop, clear }
}
