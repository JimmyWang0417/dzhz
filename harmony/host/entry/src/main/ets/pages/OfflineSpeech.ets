import { speechRecognizer } from '@kit.CoreSpeechKit'
import { util } from '@kit.ArkTS'

// One foreground operation. Never route audio to a network recognizer.
export class OfflineSpeech {
  private owner: number = 0
  private abort?: () => void

  cancel(id?: number): void {
    if (id === undefined || id === this.owner) this.abort?.()
  }

  recognize(id: number, body: string): Promise<string> {
    if (this.owner !== 0 || id <= 0 || !body || body.length > 2350000) {
      return Promise.reject(new Error('语音输入不可用'))
    }
    const audio = new util.Base64Helper().decodeSync(body)
    if (!audio.length || audio.length > 1760000 || audio.length % 2 !== 0) {
      return Promise.reject(new Error('录音长度无效'))
    }
    const session = 'pcm_' + id
    this.owner = id
    return new Promise<string>((resolve, reject) => {
      let engine: speechRecognizer.SpeechRecognitionEngine | undefined = undefined
      let timer = -1
      let deadline = -1
      let offset = 0
      let text = ''
      let started = false
      let done = false
      const close = (success: boolean): void => {
        if (done) return
        done = true
        clearTimeout(timer)
        clearTimeout(deadline)
        this.abort = undefined
        this.owner = 0
        audio.fill(0)
        if (!success) {
          try { engine?.cancel(session) } catch (_) {}
        }
        try { engine?.shutdown() } catch (_) {}
        if (success && offset >= audio.length) resolve(text)
        else reject(new Error('本机语音识别未完成'))
      }
      this.abort = () => close(false)
      deadline = setTimeout(() => close(false), 70000)
      const feed = (): void => {
        if (done || !engine) return
        try {
          if (offset >= audio.length) {
            engine.finish(session)
            return
          }
          const frame = new Uint8Array(1280)
          frame.set(audio.subarray(offset, offset + 1280))
          offset += 1280
          engine.writeAudio(session, frame)
          if (!done) timer = setTimeout(feed, 40)
        } catch (_) { close(false) }
      }
      speechRecognizer.createEngine({
        language: 'zh-CN', online: 1, extraParams: { 'recognizerMode': 'long' }
      }).then((created: speechRecognizer.SpeechRecognitionEngine) => {
        if (done) {
          created.shutdown()
          return
        }
        engine = created
        created.setListener({
          onStart: (s: string, message: string): void => {
            if (done || s !== session || started) return
            started = true
            feed()
          },
          onEvent: (s: string, code: number, message: string): void => {},
          onResult: (s: string, result: speechRecognizer.SpeechRecognitionResult): void => {
            if (!done && s === session && result.isFinal) text += result.result
          },
          onComplete: (s: string, message: string): void => { if (s === session) close(true) },
          onError: (s: string, code: number, message: string): void => { if (s === session) close(false) }
        })
        created.startListening({
          sessionId: session, audioInfo: { audioType: 'pcm', sampleRate: 16000, soundChannel: 1, sampleBit: 16 }
        })
      }).catch(() => close(false))
    })
  }
}
