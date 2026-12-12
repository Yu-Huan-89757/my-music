        private val BRIDGE_JS = """
            (function() {
              if (window.__hiMusicBridge) return;
              window.__hiMusicBridge = true;

              // ---------- Selectors verified against the live site ----------
              // The player is a React app. Confirmed DOM (see probe.js):
              //   .pl-name-row > h1     -> "未在播放" or "歌名 - 歌手"
              //   .pl-art              -> cover, exposed via CSS background-image
              //   .pl-play             -> play/pause toggle (icon button, no label)
              //   button[title="上一首"] -> previous
              //   button[title="下一首"] -> next
              //   audio                -> single <audio>, src assigned dynamically
              var SEL = {
                nameRow: '.pl-name-row',
                art: '.pl-art',
                play: '.pl-play',
                prev: 'button[title="上一首"]',
                next: 'button[title="下一首"]',
                audio: 'audio'
              };

              function media() {
                return document.querySelector(SEL.audio) ||
                       document.querySelector('video');
              }
              function q(sel) { return document.querySelector(sel); }
              function click(sel) {
                var el = q(sel);
                if (!el) return false;
                try { el.click(); return true; } catch (e) { return false; }
              }

              // ---------- 1. Real playback state -> native foreground service ----------
              var lastState = null;
              function report() {
                var m = media();
                if (!m) return;
                var playing = !m.paused && !m.ended && m.readyState > 2;
                if (playing === lastState) return;
                lastState = playing;
                try { window.HiMusic.onPlaybackState(playing); } catch (e) {}
              }

              function attach() {
                var m = media();
                if (!m || m.__hiMusicHooked) return;
                m.__hiMusicHooked = true;
                ['play', 'playing', 'pause', 'ended', 'waiting', 'stalled']
                  .forEach(function(ev) { m.addEventListener(ev, report); });
                report();
              }

              attach();

              function safeObserve(fn, flag) {
                var target = document.documentElement || document.body;
                if (!target || target[flag]) return;
                target[flag] = true;
                try {
                  new MutationObserver(fn).observe(target, {
                    childList: true, subtree: true, characterData: true
                  });
                } catch (e) {}
              }

              safeObserve(attach, '__hiMusicAttachObserved');
              setInterval(attach, 2000);

              // ---------- 2. Media Session -> lock screen / notification ----------
              if (!('mediaSession' in navigator)) return;
              var session = navigator.mediaSession;

              function textOf(el) {
                if (!el) return '';
                var t = (el.innerText || el.textContent || '').trim();
                return t.length > 0 && t.length < 120 ? t : '';
              }

              function scrapeMeta() {
                var row = q(SEL.nameRow);
                var raw = textOf(row ? (row.querySelector('h1') || row) : null);

                if (!raw || raw.indexOf('未在播放') === 0) {
                  return { title: 'Hi Music', artist: '', artwork: [] };
                }

                var title = raw, artist = '';
                var parts = raw.split(/\s+[-–—]\s+/);
                if (parts.length >= 2) {
                  title = parts[0].trim();
                  artist = parts.slice(1).join(' - ').trim();
                }

                var artwork = [];
                var art = q(SEL.art);
                if (art) {
                  var bg = '';
                  try { bg = getComputedStyle(art).backgroundImage || ''; } catch (e) {}
                  var m = bg.match(/url\(["']?([^"')]+)["']?\)/);
                  if (m && m[1] && m[1].indexOf('data:') !== 0) {
                    artwork = [{ src: m[1] }];
                  }
                  var img = art.querySelector('img');
                  if (!artwork.length && img) {
                    var s = img.currentSrc || img.src;
                    if (s) artwork = [{ src: s }];
                  }
                }

                return { title: title, artist: artist, album: '', artwork: artwork };
              }

              var lastMetaKey = null;
              function updateMeta() {
                try {
                  var info = scrapeMeta();
                  var key = info.title + '|' + info.artist +
                            '|' + (info.artwork[0] ? info.artwork[0].src : '');
                  if (key === lastMetaKey) return;
                  lastMetaKey = key;
                  session.metadata = new MediaMetadata(info);
                } catch (e) {}
              }

              function setHandler(action, fn) {
                try { session.setActionHandler(action, fn); } catch (e) {}
              }

              setHandler('play', function() {
                var m = media();
                if (!m) return;
                if (m.paused) click(SEL.play);
                else m.play().catch(function() {});
              });
              setHandler('pause', function() {
                var m = media();
                if (!m) return;
                if (!m.paused) click(SEL.play);
                else m.pause();
              });
              setHandler('seekbackward', function(details) {
                var m = media();
                if (!m) return;
                var d = (details && details.seekOffset) || 10;
                m.currentTime = Math.max(0, m.currentTime - d);
              });
              setHandler('seekforward', function(details) {
                var m = media();
                if (!m) return;
                var d = (details && details.seekOffset) || 10;
                m.currentTime = Math.min(m.duration || 0, m.currentTime + d);
              });
              setHandler('seekto', function(details) {
                var m = media();
                if (!m || !details || typeof details.seekTime !== 'number') return;
                m.currentTime = details.seekTime;
              });
              // next/prev click the player's own buttons so its playlist logic runs.
              setHandler('nexttrack', function() { click(SEL.next); });
              setHandler('previoustrack', function() { click(SEL.prev); });

              updateMeta();
              safeObserve(updateMeta, '__hiMusicMetaObserved');
              setInterval(updateMeta, 2000);

              // ---------- 3. Position state (lock-screen progress bar) ----------
              function syncPosition() {
                var m = media();
                if (!m || !m.duration || !isFinite(m.duration) || m.duration <= 0) return;
                try {
                  session.setPositionState({
                    duration: m.duration,
                    position: Math.min(m.currentTime, m.duration),
                    playbackRate: m.playbackRate || 1
                  });
                } catch (e) {}
              }
              ['play', 'playing', 'timeupdate', 'loadedmetadata', 'seeked']
                .forEach(function(ev) {
                  document.addEventListener(ev, syncPosition, true);
                });
            })();
        """.trimIndent()
