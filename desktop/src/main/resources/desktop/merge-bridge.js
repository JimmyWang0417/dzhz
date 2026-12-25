(function () {
  var best = __BEST__;
  var scoreWrites = new Set();
  function post(name, body) {
    try { fetch('_bridge/' + name, { method: 'POST', body: String(body), keepalive: true }).catch(function () { /* ignore */ }); } catch (e) { /* ignore */ }
  }
  function writeScore(name, body) {
    return fetch('_bridge/' + name, { method: 'POST', body: String(body), keepalive: true })
      .then(function (response) {
        if (!response.ok) throw new Error('Score write failed');
        return response;
      });
  }
  window.AndroidGameBridge = {
    playSound: function (name, rate) { post('sound', name + '\n' + (rate || 1)); },
    submitScore: function (score) {
      if (score > best) best = score;
      var request = writeScore('score', score).catch(function () { /* ignore */ });
      scoreWrites.add(request);
      request.then(function () { scoreWrites.delete(request); }).catch(function () { /* ignore */ });
    },
    clearBestScore: function () {
      return Promise.all(scoreWrites).then(function () { return writeScore('clear-score', ''); })
        .then(function () { best = 0; });
    },
    restoreBestScore: function (score) {
      return writeScore('score', score).then(function (response) { return response.text(); })
        .then(function (saved) {
          var persisted = Number(saved);
          if (!Number.isSafeInteger(persisted) || persisted < score) throw new Error('Score restore failed');
          best = Math.max(best, persisted);
          return persisted;
        });
    },
    finishRun: function (score) { post('finish', score); },
    progress: function (score, over) { post('progress', score + ',' + over); },
    bestScore: function () { return best; }
  };
  var polling = false;
  setInterval(function () {
    // 同一时刻只留一个在途请求：并发轮询的响应可能乱序，后到的 pause 会盖掉先到的 resume
    if (polling) return;
    polling = true;
    fetch('_bridge/poll', { method: 'POST', body: '' })
      .then(function (r) { return r.text(); })
      .then(function (c) {
        if (c === 'pause' && window.pauseGame) window.pauseGame();
        else if (c === 'resume' && window.resumeGame) window.resumeGame();
        else if (c === 'restart' && window.restartGame) window.restartGame();
      }).catch(function () { /* ignore */ }).then(function () { polling = false; }).catch(function () { polling = false; });
  }, 400);
})();