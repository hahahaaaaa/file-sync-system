import { ref, onUnmounted } from 'vue'
import { Client } from '@stomp/stompjs'
import { getWsBaseUrl } from '@/utils/desktopRuntime'

let stompClient = null
const isConnected = ref(false)

export function useStompClient() {
  const connect = () => {
    return new Promise((resolve, reject) => {
      // 如果已经连接，直接返回
      if (stompClient && stompClient.connected) {
        console.log('[STOMP] Already connected')
        resolve()
        return
      }

      // 获取 token
      const token = localStorage.getItem('token') || sessionStorage.getItem('token')

      const wsUrl = getWsBaseUrl()
      
      console.log('[STOMP] Connecting to:', wsUrl)

      stompClient = new Client({
        brokerURL: wsUrl,
        connectHeaders: {
          Authorization: token ? `Bearer ${token}` : ''
        },
        debug: (str) => {
          console.debug('[STOMP Debug]', str)
        },
        reconnectDelay: 5000, // 5 秒后自动重连
        heartbeatIncoming: 4000,
        heartbeatOutgoing: 4000,
        onConnect: (frame) => {
          console.log('[STOMP] Connected successfully', frame)
          isConnected.value = true
          resolve()
        },
        onStompError: (frame) => {
          console.error('[STOMP] STOMP Error', frame)
          isConnected.value = false
          reject(new Error(frame.headers?.message || 'STOMP protocol error'))
        },
        onWebSocketError: (event) => {
          console.error('[WebSocket] Connection Error', event)
          isConnected.value = false
          // 不 reject，让重连机制生效
        },
        onDisconnect: (frame) => {
          console.log('[STOMP] Disconnected', frame)
          isConnected.value = false
        }
      })

      stompClient.activate()
      
      // 设置超时
      setTimeout(() => {
        if (!isConnected.value) {
          console.warn('[STOMP] Connection timeout')
          reject(new Error('Connection timeout'))
        }
      }, 10000)
    })
  }

  const disconnect = () => {
    if (stompClient) {
      stompClient.deactivate()
      stompClient = null
      isConnected.value = false
      console.log('[STOMP] Client deactivated')
    }
  }

  const subscribe = (destination, callback) => {
    if (!stompClient || !stompClient.connected) {
      console.error('[STOMP] Cannot subscribe - not connected')
      return null
    }

    console.log('[STOMP] Subscribing to:', destination)
    const subscription = stompClient.subscribe(destination, (message) => {
      console.log('[STOMP] Message received from', destination)
      callback(message)
    })
    return subscription
  }

  const publish = (destination, message) => {
    if (!stompClient || !stompClient.connected) {
      console.error('[STOMP] Cannot publish - not connected')
      return
    }

    stompClient.publish({
      destination,
      body: JSON.stringify(message)
    })
  }

  // 组件卸载时自动断开连接
  onUnmounted(() => {
    console.log('[STOMP] Component unmounting, disconnecting...')
    disconnect()
  })

  return {
    connect,
    disconnect,
    subscribe,
    publish,
    isConnected
  }
}
