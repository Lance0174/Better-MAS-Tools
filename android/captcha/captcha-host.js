const providerOrigin = 'https://captcha.bmat.invalid'

window.addEventListener('message', event => {
  if (event.source !== null || event.data !== 'bmat-captcha' || event.ports.length !== 1) return

  const port = event.ports[0]
  const config = JSON.parse(decodeURIComponent(location.hash.slice(1)))
  const frame = document.createElement('iframe')
  frame.title = '安全验证'
  frame.sandbox = config.alicom ? 'allow-scripts' : 'allow-scripts allow-same-origin'
  frame.referrerPolicy = 'no-referrer'
  const path = config.alicom ? '/assets/jiaojiaojiao-captcha.html' : '/captcha.html'
  frame.src = providerOrigin + path + '#' + encodeURIComponent(
    JSON.stringify({ ...config, parentOrigin: location.origin })
  )

  window.addEventListener('message', response => {
    if (response.source !== frame.contentWindow ||
        response.origin !== (config.alicom ? 'null' : providerOrigin)) return
    const data = response.data
    if (!data || data.kind !== 'community-captcha' || data.nonce !== config.nonce) return
    port.postMessage(JSON.stringify(data))
  })
  document.body.append(frame)
}, { once: true })
