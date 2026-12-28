// Shows a notification for each push. Pushes carry no content, so the text comes from the server.
// Keep the API address in step with API_BASE in Api.kt.
const api = self.location.hostname === 'localhost' ? 'http://localhost:8080' : '/web-two-way-radio/server'

self.addEventListener('push', (event) => event.waitUntil(show()))

async function show() {
  let title = '새 무전이 도착했습니다'
  let options = { icon: 'icon-192.png', tag: 'radio' }
  try {
    const response = await fetch(`${api}/clips/latest`, { credentials: 'include', signal: AbortSignal.timeout(5000) })
    if (response.ok) {
      const clip = await response.json()
      title = `${clip.userName}님의 무전`
      options = { ...options, tag: `channel-${clip.channelId}`, body: clip.textV2 || clip.textV1 || '녹음을 들어 보세요.' }
    }
  } catch {
    // Browsers require a notification for every push, so the general one is shown.
  }
  await self.registration.showNotification(title, options)
}

self.addEventListener('notificationclick', (event) => {
  event.notification.close()
  event.waitUntil(
    self.clients.matchAll({ type: 'window' }).then((windows) => windows[0]?.focus() ?? self.clients.openWindow('./')),
  )
})
