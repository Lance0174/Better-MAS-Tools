// SPDX-License-Identifier: AGPL-3.0-or-later
// 皎皎角验证流程参考 ZEROPOINTIX/5-in-1-auto-checkin (bcd56d3)。SDK 从官方站点加载。
const config = JSON.parse(decodeURIComponent(location.hash.slice(1)))
const notify = data =>
  parent.postMessage(
    { kind: 'community-captcha', nonce: config.nonce, ...data },
    config.parentOrigin
  )

let captcha
let finished = false
function finish(data) {
  if (finished) return
  finished = true
  notify(data)
}

notify({ loading: true })
const script = document.createElement('script')
script.src = 'https://dnabbs.yingxiong.com/lib/ct4.js'
script.onerror = () => finish({ error: true })
script.onload = () => {
  try {
    window.initAlicom4(
      { captchaId: config.captchaId, product: 'bind', https: true, clientType: 'android' },
      instance => {
        captcha = instance
        captcha.onReady(() => {
          notify({ ready: true })
          captcha.showCaptcha()
        })
        captcha.onSuccess(() => {
          const result = captcha.getValidate()
          if (result) finish({ solution: { verification: JSON.stringify(result) } })
          else finish({ error: true })
        })
        captcha.onError(() => finish({ error: true }))
        captcha.onClose?.(() => finish({ closed: true }))
      }
    )
  } catch {
    finish({ error: true })
  }
}
window.addEventListener('securitypolicyviolation', event => {
  if (event.effectiveDirective === 'script-src-elem') finish({ error: true, reason: 'policy' })
})
window.addEventListener('pagehide', () => captcha?.destroy?.(), { once: true })
document.head.append(script)
