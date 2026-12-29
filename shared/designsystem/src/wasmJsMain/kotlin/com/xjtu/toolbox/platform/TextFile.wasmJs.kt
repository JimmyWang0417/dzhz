@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.xjtu.toolbox.platform

import com.xjtu.toolbox.ui.l10n.CommonStrings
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
        {
            val msg = if (it.isBlank()) textReadFailure() else CommonStrings.current.textFileReadFailedDetail(it)
            pending.resumeWithException(IllegalStateException(msg))
        },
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
      onError(String((e && e.message) || e || ''));
    });
  };
  // Modern browser 'cancel' event (older browsers skip it silently)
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
