/* Auralis Desktop Audio Engine
 * Dual-Deck Equal-Power Crossfade + 6-Band Parametric EQ + Loudness Compressor + Live FFT + Skip Silence + Windows SMTC
 */
(function (global) {
  'use strict';

  const EQ_FREQS = [60, 170, 400, 1000, 3500, 10000];
  const EQ_PRESETS = {
    'Phẳng': [0, 0, 0, 0, 0, 0],
    'Trầm sâu': [6.0, 4.2, 1.5, 0, 1.2, 2.0],
    'Giọng hát': [-1.5, 0, 2.5, 4.2, 3.2, 1.0],
    'Rạp chiếu': [4.5, 2.5, -1.0, 1.5, 3.8, 5.0],
    'Acoustic': [2.0, 1.5, 2.2, 1.8, 3.0, 2.5],
    'Đêm khuya': [-2.0, 1.5, 2.5, 1.0, -1.5, -3.0]
  };

  function equalPowerGains(t) {
    const clamped = Math.max(0, Math.min(1, t));
    const angle = clamped * (Math.PI / 2);
    return {
      outGain: Math.cos(angle),
      inGain: Math.sin(angle)
    };
  }

  class AuralisAudioEngine {
    constructor(callbacks = {}) {
      this.cb = callbacks;
      this.proxyBaseUrl = '';
      this.ctx = null;
      this.decks = [this._createDeck(), this._createDeck()];
      this.activeIdx = 0;
      this.sources = [null, null];
      this.deckGains = [null, null];
      this.eqFilters = [];
      this.compressor = null;
      this.masterGain = null;
      this.analyser = null;
      this.freqData = null;
      this.timeData = null;

      this.volume = 0.85;
      this.muted = false;
      this.playbackRate = 1.0;
      this.audioQuality = 256;
      this.crossfadeMode = 'crossfade';
      this.crossfadeSec = 5;
      this.loudnessNorm = true;
      this.eqEnabled = false;
      this.eqBands = [0, 0, 0, 0, 0, 0];
      this.skipSilence = false;
      this.pauseOnMute = false;

      this.currentTrack = null;
      this.standbyTrack = null;
      this._isPrimedOnly = false;
      this.primedPositionMs = 0;
      this._pendingSeekSec = 0;
      this._retryTrackId = null;
      this._loadedMetaHandlers = [null, null];
      this.crossfading = false;
      this.crossfadeTimer = null;
      this.crossfadeStartMs = 0;
      this.crossfadeDurationMs = 5000;
      this.silenceFrames = 0;
      this.lastTickMs = 0;
      this._lastMediaPosSyncMs = 0;
      this._mediaHandlersBound = false;

      this._bindDeckEvents(0);
      this._bindDeckEvents(1);
      this._bindMediaSessionHandlers();
      this._startMonitorLoop();
    }

    _createDeck() {
      const el = new Audio();
      el.crossOrigin = 'anonymous';
      el.preload = 'auto';
      el.hidden = true;
      el.setAttribute('aria-hidden', 'true');
      try {
        if (global.document && global.document.body) {
          global.document.body.appendChild(el);
        }
      } catch {
        // Safe in headless/non-DOM unit tests
      }
      return el;
    }

    setProxyBaseUrl(url) {
      this.proxyBaseUrl = url || '';
    }

    ensureGraph() {
      if (this.ctx) {
        if (this.ctx.state === 'suspended') this.ctx.resume().catch(() => {});
        return;
      }
      const AC = global.AudioContext || global.webkitAudioContext;
      this.ctx = new AC();

      // 6-Band Parametric Equalizer chain
      this.eqFilters = EQ_FREQS.map((freq, idx) => {
        const f = this.ctx.createBiquadFilter();
        f.type = idx === 0 ? 'lowshelf' : idx === EQ_FREQS.length - 1 ? 'highshelf' : 'peaking';
        f.frequency.value = freq;
        f.Q.value = idx === 0 || idx === EQ_FREQS.length - 1 ? 0.7 : 1.15;
        f.gain.value = this.eqEnabled ? this.eqBands[idx] || 0 : 0;
        return f;
      });

      this.compressor = this.ctx.createDynamicsCompressor();
      this.masterGain = this.ctx.createGain();
      this.masterGain.gain.value = this.muted ? 0 : this.volume;

      this.analyser = this.ctx.createAnalyser();
      this.analyser.fftSize = 256;
      this.analyser.smoothingTimeConstant = 0.8;
      this.freqData = new Uint8Array(this.analyser.frequencyBinCount);
      this.timeData = new Uint8Array(this.analyser.fftSize);

      // Connect EQ filters in series
      for (let i = 0; i < this.eqFilters.length - 1; i++) {
        this.eqFilters[i].connect(this.eqFilters[i + 1]);
      }

      const eqTail = this.eqFilters[this.eqFilters.length - 1];
      eqTail.connect(this.compressor);
      this.compressor.connect(this.masterGain);
      this.masterGain.connect(this.analyser);
      this.analyser.connect(this.ctx.destination);

      for (let i = 0; i < 2; i++) {
        this.sources[i] = this.ctx.createMediaElementSource(this.decks[i]);
        this.deckGains[i] = this.ctx.createGain();
        this.deckGains[i].gain.value = i === this.activeIdx ? 1 : 0;
        this.sources[i].connect(this.deckGains[i]);
        this.deckGains[i].connect(this.eqFilters[0]);
      }

      this._applyCompressor();
    }

    _applyCompressor() {
      if (!this.compressor || !this.ctx) return;
      const now = this.ctx.currentTime;
      if (this.loudnessNorm) {
        this.compressor.threshold.setTargetAtTime(-16, now, 0.05);
        this.compressor.knee.setTargetAtTime(18, now, 0.05);
        this.compressor.ratio.setTargetAtTime(3.2, now, 0.05);
        this.compressor.attack.setTargetAtTime(0.008, now, 0.05);
        this.compressor.release.setTargetAtTime(0.22, now, 0.05);
      } else {
        this.compressor.threshold.setTargetAtTime(0, now, 0.05);
        this.compressor.ratio.setTargetAtTime(1, now, 0.05);
      }
    }

    applySettings(s = {}) {
      if (typeof s.audioQuality === 'number') this.audioQuality = s.audioQuality;
      if (typeof s.crossfadeMode === 'string') this.crossfadeMode = s.crossfadeMode;
      if (typeof s.crossfadeSec === 'number') this.crossfadeSec = Math.max(1, Math.min(12, s.crossfadeSec));
      if (typeof s.loudnessNorm === 'boolean') {
        this.loudnessNorm = s.loudnessNorm;
        this._applyCompressor();
      }
      if (typeof s.eqEnabled === 'boolean') this.eqEnabled = s.eqEnabled;
      if (Array.isArray(s.eqBands) && s.eqBands.length === 6) {
        this.eqBands = s.eqBands.map((v) => Math.max(-12, Math.min(12, Number(v) || 0)));
      }
      if (typeof s.skipSilence === 'boolean') this.skipSilence = s.skipSilence;
      if (typeof s.pauseOnMute === 'boolean') this.pauseOnMute = s.pauseOnMute;
      if (typeof s.playbackRate === 'number') {
        this.playbackRate = Math.max(0.5, Math.min(2.0, s.playbackRate));
        this.decks[this.activeIdx].playbackRate = this.playbackRate;
        this._syncMediaSessionState(true);
      }
      this._syncEqNodes();
    }

    _syncEqNodes() {
      if (!this.eqFilters.length || !this.ctx) return;
      const now = this.ctx.currentTime;
      this.eqFilters.forEach((f, idx) => {
        const gain = this.eqEnabled ? this.eqBands[idx] || 0 : 0;
        f.gain.setTargetAtTime(gain, now, 0.03);
      });
    }

    buildStreamUrl(track, retry = false) {
      if (!track || !this.proxyBaseUrl) return '';
      if (track.source === 'LOCAL' && track.localPath) {
        return `${this.proxyBaseUrl}/stream/local?path=${encodeURIComponent(track.localPath)}`;
      }
      const suffix = retry ? `&retry=1&t=${Date.now()}` : '';
      return `${this.proxyBaseUrl}/stream/audio?id=${encodeURIComponent(track.id)}&q=${this.audioQuality}${suffix}`;
    }

    _bindDeckEvents(idx) {
      const deck = this.decks[idx];
      deck.addEventListener('play', () => {
        if (idx === this.activeIdx) {
          this._syncMediaSessionState(true);
          this.cb.onStateChange?.(this.getSnapshot());
        }
      });
      deck.addEventListener('pause', () => {
        if (idx === this.activeIdx && !this.crossfading) {
          this._syncMediaSessionState(true);
          this.cb.onStateChange?.(this.getSnapshot());
        }
      });
      deck.addEventListener('waiting', () => {
        if (idx === this.activeIdx) this.cb.onLoadingChange?.(true);
      });
      deck.addEventListener('playing', () => {
        if (idx === this.activeIdx) {
          this._retryTrackId = null;
          this.cb.onLoadingChange?.(false);
          this.cb.onPlaybackRecovered?.();
          this._syncMediaSessionState(true);
          this.cb.onStateChange?.(this.getSnapshot());
        }
      });
      deck.addEventListener('loadedmetadata', () => {
        if (idx === this.activeIdx) {
          this._syncMediaSessionState(true);
          this.cb.onStateChange?.(this.getSnapshot());
        }
      });
      deck.addEventListener('durationchange', () => {
        if (idx === this.activeIdx) {
          this._syncMediaSessionState(true);
        }
      });
      deck.addEventListener('seeked', () => {
        if (idx === this.activeIdx) {
          this._syncMediaSessionState(true);
        }
      });
      deck.addEventListener('ratechange', () => {
        if (idx === this.activeIdx) {
          this._syncMediaSessionState(true);
        }
      });
      deck.addEventListener('ended', () => {
        if (idx === this.activeIdx && !this.crossfading) {
          this._syncMediaSessionState(true);
          this.cb.onTrackEnded?.();
        }
      });
      deck.addEventListener('error', () => {
        if (idx !== this.activeIdx || !this.currentTrack || !deck.getAttribute('src')) return;
        // Transparent one-shot failover retry via fresh YouTube client before ever skipping track!
        if (this.currentTrack.source !== 'LOCAL' && this._retryTrackId !== this.currentTrack.id) {
          const retryingId = this.currentTrack.id;
          this._retryTrackId = retryingId;
          const resumeAt = Number.isFinite(deck.currentTime) && deck.currentTime > 1 ? deck.currentTime : this._pendingSeekSec;
          this.cb.onLoadingChange?.(true);
          deck.src = this.buildStreamUrl(this.currentTrack, true);
          deck.playbackRate = this.playbackRate;
          if (resumeAt > 0.5) {
            deck.addEventListener('loadedmetadata', () => {
              if (this.currentTrack?.id !== retryingId) return;
              try { deck.currentTime = resumeAt; } catch { /* ignore */ }
            }, { once: true });
          }
          deck.load();
          deck.play().catch(() => {});
          return;
        }
        this.cb.onLoadingChange?.(false);
        this.cb.onError?.('Không thể phát luồng âm thanh bài này, đang thử bài tiếp theo...');
      });
    }

    cancelCrossfade() {
      if (this.crossfadeTimer) {
        clearTimeout(this.crossfadeTimer);
        this.crossfadeTimer = null;
      }
      const now = this.ctx ? this.ctx.currentTime : 0;
      if (this.crossfading) {
        const standby = 1 - this.activeIdx;
        this.decks[standby].pause();
        this.decks[standby].removeAttribute('src');
        this.decks[standby].load();
        if (this.deckGains[this.activeIdx] && this.ctx) {
          this.deckGains[this.activeIdx].gain.cancelScheduledValues(now);
          this.deckGains[this.activeIdx].gain.setValueAtTime(1, now);
        }
        if (this.deckGains[standby] && this.ctx) {
          this.deckGains[standby].gain.cancelScheduledValues(now);
          this.deckGains[standby].gain.setValueAtTime(0, now);
        }
        this.crossfading = false;
        this.standbyTrack = null;
      }
    }

    primeTrack(track, positionMs = 0) {
      if (!track) return;
      this.cancelCrossfade();
      this.currentTrack = track;
      this.standbyTrack = null;
      this._isPrimedOnly = true;
      this.primedPositionMs = Math.max(0, Number(positionMs) || 0);
      this._pendingSeekSec = 0;
      this._updateMediaSession(track);
      this._syncMediaSessionState(true);
      this.cb.onStateChange?.(this.getSnapshot());
    }

    async playTrack(track, startAtSec = 0) {
      if (!track) return;
      this.ensureGraph();
      this.cancelCrossfade();
      if (this.ctx && this.ctx.state === 'suspended') {
        await this.ctx.resume().catch(() => {});
      }

      this.currentTrack = track;
      this.standbyTrack = null;
      this._isPrimedOnly = false;
      this.primedPositionMs = 0;
      this._retryTrackId = null;
      this.silenceFrames = 0;

      const deck = this.decks[this.activeIdx];
      const standby = this.decks[1 - this.activeIdx];
      if (this._loadedMetaHandlers[this.activeIdx]) {
        deck.removeEventListener('loadedmetadata', this._loadedMetaHandlers[this.activeIdx]);
        deck.removeEventListener('canplay', this._loadedMetaHandlers[this.activeIdx]);
        this._loadedMetaHandlers[this.activeIdx] = null;
      }
      standby.pause();
      standby.removeAttribute('src');
      standby.load();

      const now = this.ctx ? this.ctx.currentTime : 0;
      if (this.deckGains[this.activeIdx] && this.ctx) {
        this.deckGains[this.activeIdx].gain.cancelScheduledValues(now);
        this.deckGains[this.activeIdx].gain.setValueAtTime(1, now);
      }
      if (this.deckGains[1 - this.activeIdx] && this.ctx) {
        this.deckGains[1 - this.activeIdx].gain.cancelScheduledValues(now);
        this.deckGains[1 - this.activeIdx].gain.setValueAtTime(0, now);
      }

      this.cb.onLoadingChange?.(true);
      const targetSec = Math.max(0, Number(startAtSec) || 0);
      this._pendingSeekSec = targetSec > 0.25 ? targetSec : 0;
      deck.src = this.buildStreamUrl(track);
      deck.playbackRate = this.playbackRate;

      if (targetSec > 0.25) {
        let seekApplied = false;
        const applyStartSeek = () => {
          if (seekApplied || this.currentTrack?.id !== track.id) return;
          seekApplied = true;
          this._pendingSeekSec = 0;
          try {
            const maxSeek = Number.isFinite(deck.duration) && deck.duration > 2 ? deck.duration - 1 : targetSec;
            deck.currentTime = Math.min(targetSec, maxSeek);
          } catch {
            // ignore seek clamp error
          }
          this.cb.onStateChange?.(this.getSnapshot());
        };
        this._loadedMetaHandlers[this.activeIdx] = applyStartSeek;
        deck.addEventListener('loadedmetadata', applyStartSeek, { once: true });
        deck.addEventListener('canplay', applyStartSeek, { once: true });
      }

      deck.load();
      this._updateMediaSession(track);
      try {
        await deck.play();
      } catch {
        this.cb.onLoadingChange?.(false);
      }
      this._syncMediaSessionState(true);
      this.cb.onStateChange?.(this.getSnapshot());
    }

    prearmNextTrack(nextTrack) {
      if (!nextTrack || !this.currentTrack) return;
      if (this.standbyTrack && this.standbyTrack.id === nextTrack.id) return;
      this.standbyTrack = nextTrack;
      const standbyIdx = 1 - this.activeIdx;
      const standby = this.decks[standbyIdx];
      standby.src = this.buildStreamUrl(nextTrack);
      standby.playbackRate = this.playbackRate;
      standby.load();
    }

    _beginCrossfade() {
      if (this.crossfading || !this.standbyTrack) return;
      this.ensureGraph();
      if (this.ctx && this.ctx.state === 'suspended') {
        this.ctx.resume().catch(() => {});
      }

      const fromIdx = this.activeIdx;
      const toIdx = 1 - this.activeIdx;
      const toDeck = this.decks[toIdx];
      const targetTrack = this.standbyTrack;
      const now = this.ctx ? this.ctx.currentTime : 0;

      if (this.crossfadeMode === 'gapless') {
        toDeck.currentTime = 0;
        toDeck.play().catch(() => {});
        this.decks[fromIdx].pause();
        if (this.deckGains[fromIdx] && this.ctx) {
          this.deckGains[fromIdx].gain.cancelScheduledValues(now);
          this.deckGains[fromIdx].gain.setValueAtTime(0, now);
        }
        if (this.deckGains[toIdx] && this.ctx) {
          this.deckGains[toIdx].gain.cancelScheduledValues(now);
          this.deckGains[toIdx].gain.setValueAtTime(1, now);
        }
        this.activeIdx = toIdx;
        this.currentTrack = targetTrack;
        this.standbyTrack = null;
        this._updateMediaSession(targetTrack);
        this._syncMediaSessionState(true);
        this.cb.onCrossfadeCommitted?.(targetTrack);
        this.cb.onStateChange?.(this.getSnapshot());
        return;
      }

      // Schedule equal-power gain ramps directly on the Web Audio C++ hardware thread
      // (immune to Chromium background window / System Tray / occluded-tab rAF throttling!)
      this.crossfading = true;
      const durSec = Math.max(0.5, this.crossfadeSec);
      this.crossfadeDurationMs = Math.round(durSec * 1000);
      this.crossfadeStartMs = performance.now();

      const steps = 64;
      const outCurve = new Float32Array(steps);
      const inCurve = new Float32Array(steps);
      for (let i = 0; i < steps; i++) {
        const { outGain, inGain } = equalPowerGains(i / (steps - 1));
        outCurve[i] = outGain;
        inCurve[i] = inGain;
      }

      const fromGain = this.deckGains[fromIdx]?.gain;
      const toGain = this.deckGains[toIdx]?.gain;
      if (fromGain && toGain && this.ctx) {
        fromGain.cancelScheduledValues(now);
        toGain.cancelScheduledValues(now);
        fromGain.setValueAtTime(1, now);
        toGain.setValueAtTime(0.001, now);
        fromGain.setValueCurveAtTime(outCurve, now, durSec);
        toGain.setValueCurveAtTime(inCurve, now, durSec);
      }

      toDeck.currentTime = 0;
      toDeck.play().catch(() => {});

      // Switch visible UI/SMTC & commit deck cleanly via unthrottled timer when ramp ends
      this.crossfadeTimer = setTimeout(() => {
        if (!this.crossfading) return;
        const doneAt = this.ctx ? this.ctx.currentTime : 0;
        this.decks[fromIdx].pause();
        this.decks[fromIdx].removeAttribute('src');
        this.decks[fromIdx].load();
        if (fromGain && this.ctx) {
          fromGain.cancelScheduledValues(doneAt);
          fromGain.setValueAtTime(0, doneAt);
        }
        if (toGain && this.ctx) {
          toGain.cancelScheduledValues(doneAt);
          toGain.setValueAtTime(1, doneAt);
        }
        this.activeIdx = toIdx;
        this.currentTrack = targetTrack;
        this.standbyTrack = null;
        this.crossfading = false;
        this.crossfadeTimer = null;
        this._updateMediaSession(targetTrack);
        this._syncMediaSessionState(true);
        this.cb.onCrossfadeCommitted?.(targetTrack);
        this.cb.onStateChange?.(this.getSnapshot());
      }, this.crossfadeDurationMs + 60);
    }

    togglePlay() {
      const deck = this.decks[this.activeIdx];
      if (!this.currentTrack) return;
      if (this._isPrimedOnly) {
        const resumeTrack = this.currentTrack;
        const resumeSec = this.primedPositionMs / 1000;
        this.playTrack(resumeTrack, resumeSec).then(() => {
          this.cb.onPrimedResumed?.(resumeTrack);
        });
        return;
      }
      this.ensureGraph();
      if (deck.paused) {
        deck.play().catch(() => {});
      } else {
        this.cancelCrossfade();
        deck.pause();
      }
      this.cb.onStateChange?.(this.getSnapshot());
    }

    pause() {
      if (this._isPrimedOnly) return;
      this.cancelCrossfade();
      this.decks[this.activeIdx].pause();
      this.cb.onStateChange?.(this.getSnapshot());
    }

    resume() {
      if (!this.currentTrack) return;
      if (this._isPrimedOnly) {
        const resumeTrack = this.currentTrack;
        const resumeSec = this.primedPositionMs / 1000;
        this.playTrack(resumeTrack, resumeSec).then(() => {
          this.cb.onPrimedResumed?.(resumeTrack);
        });
        return;
      }
      this.ensureGraph();
      this.decks[this.activeIdx].play().catch(() => {});
      this.cb.onStateChange?.(this.getSnapshot());
    }

    seekToSec(sec) {
      if (this._isPrimedOnly && this.currentTrack) {
        const resumeTrack = this.currentTrack;
        const target = Math.max(0, Number(sec) || 0);
        this.playTrack(resumeTrack, target).then(() => {
          this.cb.onPrimedResumed?.(resumeTrack);
        });
        return;
      }
      const deck = this.decks[this.activeIdx];
      if (!deck || !Number.isFinite(deck.duration)) return;
      this.cancelCrossfade();
      this._pendingSeekSec = 0;
      deck.currentTime = Math.max(0, Math.min(deck.duration - 0.1, sec));
      this._syncMediaSessionState(true);
      this.cb.onStateChange?.(this.getSnapshot());
    }

    setVolume(val) {
      this.volume = Math.max(0, Math.min(1, Number(val)));
      this.muted = this.volume <= 0.001;
      if (this.masterGain && this.ctx) {
        this.masterGain.gain.setTargetAtTime(this.muted ? 0 : this.volume, this.ctx.currentTime, 0.02);
      } else {
        this.decks.forEach((d) => { d.volume = this.volume; });
      }
      if (this.muted && this.pauseOnMute && !this.decks[this.activeIdx].paused) {
        this.pause();
      }
      this.cb.onStateChange?.(this.getSnapshot());
    }

    toggleMute() {
      if (this.muted) {
        this.setVolume(this.volume > 0.05 ? this.volume : 0.7);
      } else {
        this.muted = true;
        if (this.masterGain && this.ctx) {
          this.masterGain.gain.setTargetAtTime(0, this.ctx.currentTime, 0.02);
        }
        if (this.pauseOnMute && !this.decks[this.activeIdx].paused) {
          this.pause();
        }
        this.cb.onStateChange?.(this.getSnapshot());
      }
    }

    getSpectrumBins(count = 24) {
      if (!this.analyser || !this.freqData || this.decks[this.activeIdx].paused) {
        return new Array(count).fill(0);
      }
      this.analyser.getByteFrequencyData(this.freqData);
      const out = new Array(count).fill(0);
      const step = Math.max(1, Math.floor((this.freqData.length * 0.72) / count));
      for (let i = 0; i < count; i++) {
        let sum = 0;
        for (let j = 0; j < step; j++) sum += this.freqData[i * step + j] || 0;
        out[i] = sum / (step * 255);
      }
      return out;
    }

    getExactPositionMs() {
      if (this._isPrimedOnly && this.currentTrack) return this.primedPositionMs;
      const deck = this.decks[this.activeIdx];
      const rawSec = Number.isFinite(deck?.currentTime) ? deck.currentTime : 0;
      if (this._pendingSeekSec > 0 && rawSec < 0.5) return Math.round(this._pendingSeekSec * 1000);
      return Math.round(rawSec * 1000);
    }

    getSnapshot() {
      const deck = this.decks[this.activeIdx];
      if (this._isPrimedOnly && this.currentTrack) {
        const durMs = Math.max(0, Math.round(this.currentTrack.durationMs || 0));
        const posMs = durMs > 0 ? Math.min(this.primedPositionMs, durMs) : this.primedPositionMs;
        return {
          track: this.currentTrack,
          isPlaying: false,
          positionMs: posMs,
          durationMs: durMs,
          volume: this.muted ? 0 : this.volume,
          muted: this.muted,
          crossfading: false,
          primed: true
        };
      }
      const durationSec = Number.isFinite(deck.duration) && deck.duration > 0
        ? deck.duration
        : (this.currentTrack?.durationMs || 0) / 1000;
      const rawPosSec = Number.isFinite(deck.currentTime) ? deck.currentTime : 0;
      const positionSec =
        this._pendingSeekSec > 0 && rawPosSec < 0.5 ? this._pendingSeekSec : rawPosSec;
      return {
        track: this.currentTrack,
        isPlaying: Boolean(this.currentTrack && !deck.paused && !deck.ended),
        positionMs: Math.round(positionSec * 1000),
        durationMs: Math.round(durationSec * 1000),
        volume: this.muted ? 0 : this.volume,
        muted: this.muted,
        crossfading: this.crossfading,
        primed: false
      };
    }

    _resolveMediaSessionArtwork(track) {
      const list = [];
      if (track && typeof track.artworkUrl === 'string' && track.artworkUrl.trim()) {
        list.push({ src: track.artworkUrl.trim() });
      }
      if (!list.length) {
        try {
          if (global.location && global.location.href) {
            const fallbackSrc = new URL('../assets/auralis.png', global.location.href).href;
            list.push({ src: fallbackSrc, sizes: '512x512', type: 'image/png' });
          }
        } catch {
          // ignore invalid base URL in tests
        }
      }
      return list;
    }

    _bindMediaSessionHandlers() {
      const nav = global.navigator;
      if (!nav || !('mediaSession' in nav) || !nav.mediaSession || this._mediaHandlersBound) return;
      const ms = nav.mediaSession;
      const safeSet = (action, fn) => {
        try {
          ms.setActionHandler(action, fn);
        } catch {
          // Action unsupported on this Chromium build
        }
      };
      safeSet('play', () => this.resume());
      safeSet('pause', () => this.pause());
      safeSet('stop', () => this.pause());
      safeSet('previoustrack', () => this.cb.onMediaPrev?.());
      safeSet('nexttrack', () => this.cb.onMediaNext?.());
      safeSet('seekto', (details) => {
        if (details && typeof details.seekTime === 'number') this.seekToSec(details.seekTime);
      });
      safeSet('seekbackward', (details) => {
        const offset = details && typeof details.seekOffset === 'number' ? details.seekOffset : 10;
        this.seekToSec(Math.max(0, this.getExactPositionMs() / 1000 - offset));
      });
      safeSet('seekforward', (details) => {
        const offset = details && typeof details.seekOffset === 'number' ? details.seekOffset : 10;
        this.seekToSec(this.getExactPositionMs() / 1000 + offset);
      });
      this._mediaHandlersBound = true;
    }

    _syncMediaSessionState(forcePosition = false) {
      const nav = global.navigator;
      if (!nav || !('mediaSession' in nav) || !nav.mediaSession) return;
      const ms = nav.mediaSession;
      try {
        if (!this.currentTrack) {
          ms.playbackState = 'none';
          return;
        }
        const snap = this.getSnapshot();
        ms.playbackState = snap.isPlaying ? 'playing' : 'paused';

        const now = Date.now();
        if (!forcePosition && now - this._lastMediaPosSyncMs < 1000) return;

        if (typeof ms.setPositionState === 'function') {
          const durationSec = snap.durationMs / 1000;
          if (Number.isFinite(durationSec) && durationSec > 0) {
            const positionSec = Math.max(0, Math.min(durationSec, snap.positionMs / 1000));
            const rate = Number.isFinite(this.playbackRate) && this.playbackRate > 0 ? this.playbackRate : 1.0;
            ms.setPositionState({
              duration: durationSec,
              playbackRate: rate,
              position: positionSec
            });
            this._lastMediaPosSyncMs = now;
          }
        }
      } catch {
        // Ignore transient invalid position state before metadata duration settles
      }
    }

    _updateMediaSession(track) {
      const nav = global.navigator;
      if (!nav || !('mediaSession' in nav) || !nav.mediaSession || !track) return;
      try {
        this._bindMediaSessionHandlers();
        const MetaCtor = global.MediaMetadata;
        if (typeof MetaCtor === 'function') {
          nav.mediaSession.metadata = new MetaCtor({
            title: track.title || 'Auralis',
            artist: track.artist || 'Auralis Desktop',
            album: track.album || 'Auralis Spatial Studio',
            artwork: this._resolveMediaSessionArtwork(track)
          });
        }
        this._syncMediaSessionState(true);
      } catch {
        // ignore unsupported browser mediaSession action
      }
    }

    _startMonitorLoop() {
      setInterval(() => {
        const deck = this.decks[this.activeIdx];
        if (!this.currentTrack || deck.paused) return;

        const dur = deck.duration;
        const pos = deck.currentTime;
        if (Number.isFinite(dur) && dur > 12) {
          const remaining = dur - pos;
          const leadWindow = this.crossfadeMode === 'crossfade' ? this.crossfadeSec : 0.35;

          // Pre-arm standby deck 9 seconds before end
          if (remaining <= Math.max(leadWindow + 4, 9) && !this.standbyTrack && !this.crossfading) {
            const nextTrack = this.cb.getNextTrack?.();
            if (nextTrack) this.prearmNextTrack(nextTrack);
          }

          // Trigger equal-power crossfade or gapless handoff cleanly
          if (remaining <= leadWindow && this.standbyTrack && !this.crossfading) {
            this._beginCrossfade();
          }
        }

        // Skip Silence detector (only when user enables it, near silent intros/outros or dead air)
        if (this.skipSilence && this.analyser && this.timeData && !this.crossfading && Number.isFinite(dur) && pos > 1.5 && dur - pos > 1.5) {
          this.analyser.getByteTimeDomainData(this.timeData);
          let sumSq = 0;
          for (let i = 0; i < this.timeData.length; i++) {
            const norm = (this.timeData[i] - 128) / 128;
            sumSq += norm * norm;
          }
          const rms = Math.sqrt(sumSq / this.timeData.length);
          if (rms < 0.008) {
            this.silenceFrames += 1;
            if (this.silenceFrames >= 6) {
              deck.currentTime = Math.min(dur - 0.5, pos + 0.65);
              this.silenceFrames = 0;
            }
          } else {
            this.silenceFrames = 0;
          }
        }

        const now = Date.now();
        if (now - this.lastTickMs >= 140) {
          this.lastTickMs = now;
          this._syncMediaSessionState(false);
          this.cb.onTimeTick?.(this.getSnapshot());
        }
      }, 150);
    }
  }

  global.AuralisAudioEngine = AuralisAudioEngine;
  global.AURALIS_EQ_FREQS = EQ_FREQS;
  global.AURALIS_EQ_PRESETS = EQ_PRESETS;
  global.auralisEqualPowerGains = equalPowerGains;
})(window);
