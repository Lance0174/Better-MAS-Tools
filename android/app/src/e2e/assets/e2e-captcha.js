// 只随无外网权限的 E2E APK 分发，模拟 SDK 回调供 WebView UI 测试。
function testCaptcha(solution, initialize) {
  let success
  let button
  initialize({
    onReady(callback) { setTimeout(callback, 0) },
    onSuccess(callback) { success = callback },
    onError() {},
    onClose() {},
    showCaptcha() {
      button = document.createElement('button')
      button.textContent = '完成测试验证'
      button.addEventListener('click', () => success())
      document.body.append(button)
    },
    getValidate() { return solution },
    destroy() { button?.remove() },
  })
}

window.initGeetest4 = (options, initialize) => testCaptcha({
  captcha_id: options.captchaId,
  lot_number: 'synthetic-lot',
  pass_token: 'synthetic-pass',
  gen_time: '1',
  captcha_output: 'synthetic-output',
}, initialize)
window.initAlicom4 = (_options, initialize) => testCaptcha({ proof: 'synthetic-proof' }, initialize)
