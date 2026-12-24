@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.xjtu.toolbox.platform

import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

internal actual suspend fun saveSkikoText(name: String, text: String): TextSave? {
    downloadText(name, text)
    return TextSave.Download(name)
}

internal actual suspend fun pickSkikoText(): String? = suspendCancellableCoroutine { pending ->
    pickTextFile(
        { pending.resume(it) },
        { pending.resume(null) },
        { pending.resumeWithException(IllegalStateException(it.ifEmpty { TEXT_READ_FAILURE })) },
    )
}

/** 一段文本 → 浏览器下载（UTF-8）。 */
@JsFun(
    """
(fileName, text) => {
  const blob = new Blob([text], { type: 'text/plain;charset=utf-8' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = fileName;
  a.style.display = 'none';
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 10000);
}
"""
)
external fun downloadText(fileName: String, text: String)

/** 选一个文本文件并把内容交回来；取消走 [onCancel]，读失败走 [onError]。 */
@JsFun(
    """
(onText, onCancel, onError) => {
  const input = document.createElement('input');
  input.type = 'file';
  input.accept = '.txt,.json,.md,text/plain';
  input.style.display = 'none';
  document.body.appendChild(input);
  const cleanup = () => { try { input.remove(); } catch (e) { } };
  let done = false;
  input.onchange = () => {
    if (done) { return; }
    done = true;
    const file = input.files && input.files[0];
    if (!file) { cleanup(); onCancel(); return; }
    file.text().then((t) => { cleanup(); onText(t); }, (e) => {
      cleanup();
      onError('读不出这个文件：' + String((e && e.message) || e));
    });
  };
  // 现代浏览器的「取消选择」事件（老浏览器不发，那就什么也不发生，不打扰用户）
  input.addEventListener('cancel', () => {
    if (done) { return; }
    done = true;
    cleanup();
    onCancel();
  });
  input.click();
}
"""
)
external fun pickTextFile(
    onText: (String) -> Unit,
    onCancel: () -> Unit,
    onError: (String) -> Unit,
)
