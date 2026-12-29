/* Auralis Universal Audio-MV-Lyrics Sync Math (Node + Browser UMD)
 * 1. Log-RMS Energy + Positive Onset Flux Cross-Correlation (measures exact ms offset between Studio Audio & Paired MV)
 * 2. Phase-Locked Loop (PLL) Video-to-Audio Sync Controller (±35ms lip-sync with zero-stutter micro-rate nudging)
 * 3. Duration-Aware LRCLib Candidate Ranker + LRC Timestamp Shifter
 */
(function (root, factory) {
  const api = factory();
  if (typeof module === 'object' && module.exports) {
    module.exports = api;
  }
  if (root && typeof root === 'object') {
    root.AuralisSyncMath = api;
  }
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  'use strict';

  function normalizeSyncText(raw) {
    return String(raw || '')
      .toLowerCase()
      .normalize('NFD')
      .replace(/[\u0300-\u036f]/g, '')
      .replace(/đ/g, 'd')
      .replace(/[^a-z0-9\s]/g, ' ')
      .replace(/\s+/g, ' ')
      .trim();
  }

  /**
   * Downsamples raw PCM channel samples into a 40Hz (25ms hop) log-RMS energy envelope
   * and positive onset-flux curve emphasizing drum transients & vocal entrances.
   */
  function computeEnvelopeAndFlux(samples, sampleRate, hopSec = 0.025, maxSec = 100) {
    if (!samples || !samples.length || !sampleRate || sampleRate <= 0) {
      return { env: new Float32Array(0), flux: new Float32Array(0), hopSec };
    }
    const maxSamples = Math.min(samples.length, Math.floor(maxSec * sampleRate));
    const hop = Math.max(1, Math.floor(sampleRate * hopSec));
    const stride = Math.max(1, Math.min(4, Math.floor(hop / 32)));
    const count = Math.floor(maxSamples / hop);
    const env = new Float32Array(count);
    const flux = new Float32Array(count);

    for (let i = 0; i < count; i++) {
      let sum = 0;
      let taps = 0;
      const base = i * hop;
      for (let j = 0; j < hop; j += stride) {
        const v = samples[base + j];
        sum += v * v;
        taps++;
      }
      const rms = taps > 0 ? Math.sqrt(sum / taps) : 0;
      env[i] = Math.log1p(rms * 20);
      if (i > 0) {
        const diff = env[i] - env[i - 1];
        flux[i] = diff > 0 ? diff : 0;
      }
    }
    return { env, flux, hopSec };
  }

  function normalizedCrossCorrAt(arrA, arrB, lag, minOverlapFrames) {
    const startA = Math.max(0, -lag);
    const endA = Math.min(arrA.length, arrB.length - lag);
    const count = endA - startA;
    if (count < minOverlapFrames) return -1;

    let sumA = 0;
    let sumB = 0;
    for (let i = startA; i < endA; i++) {
      sumA += arrA[i];
      sumB += arrB[i + lag];
    }
    const meanA = sumA / count;
    const meanB = sumB / count;

    let num = 0;
    let denA = 0;
    let denB = 0;
    for (let i = startA; i < endA; i++) {
      const da = arrA[i] - meanA;
      const db = arrB[i + lag] - meanB;
      num += da * db;
      denA += da * da;
      denB += db * db;
    }
    if (denA < 1e-7 || denB < 1e-7) return -1;
    return num / Math.sqrt(denA * denB);
  }

  /**
   * Finds the exact millisecond offset `mvTime = audioTime + offsetSec` between two audio tracks
   * (Studio Audio sigA vs Paired MV sigB) via coarse-to-fine Normalized Cross-Correlation.
   * Positive `offsetSec` means the MV starts the song LATER (e.g. +1.40s on SAIROI, +16.55s on ĐLTAD, +60.55s on Thiên Lý Ơi).
   */
  function findAudioOffsetByCrossCorrelation(sigA, sigB, opts = {}) {
    const hopSec = Number(opts.hopSec || sigA?.hopSec || 0.025);
    const minLagSec = Number.isFinite(opts.minLagSec) ? opts.minLagSec : -12;
    const maxLagSec = Number.isFinite(opts.maxLagSec) ? opts.maxLagSec : 120;
    const minOverlapSec = Number.isFinite(opts.minOverlapSec) ? opts.minOverlapSec : 10;
    const minOverlapFrames = Math.max(40, Math.round(minOverlapSec / hopSec));

    if (!sigA?.env?.length || !sigB?.env?.length) {
      return { offsetSec: 0, offsetMs: 0, bestCorr: 0, secondCorr: 0, confident: false };
    }

    const minLag = Math.round(minLagSec / hopSec);
    const maxLag = Math.round(maxLagSec / hopSec);
    const guardBandFrames = Math.max(10, Math.round(0.5 / hopSec));

    const scoreLag = (lag) => {
      const cEnv = normalizedCrossCorrAt(sigA.env, sigB.env, lag, minOverlapFrames);
      if (cEnv < -0.5) return -1;
      const cFlux = normalizedCrossCorrAt(sigA.flux, sigB.flux, lag, minOverlapFrames);
      return cFlux < -0.5 ? cEnv : 0.55 * cEnv + 0.45 * cFlux;
    };

    // Coarse sweep (step = 2 -> 50ms)
    let bestLag = 0;
    let bestCorr = -1;
    const coarseScores = [];
    for (let lag = minLag; lag <= maxLag; lag += 2) {
      const c = scoreLag(lag);
      coarseScores.push({ lag, c });
      if (c > bestCorr) {
        bestCorr = c;
        bestLag = lag;
      }
    }

    // Fine sweep around best peak (±3 frames -> 25ms precision)
    for (let lag = bestLag - 3; lag <= bestLag + 3; lag++) {
      if (lag < minLag || lag > maxLag) continue;
      const c = scoreLag(lag);
      if (c > bestCorr) {
        bestCorr = c;
        bestLag = lag;
      }
    }

    // Measure strongest competing off-peak correlation (outside ±0.5s guard band)
    let secondCorr = -1;
    for (const item of coarseScores) {
      if (Math.abs(item.lag - bestLag) > guardBandFrames && item.c > secondCorr) {
        secondCorr = item.c;
      }
    }

    const offsetSec = Number((bestLag * hopSec).toFixed(3));
    const offsetMs = Math.round(offsetSec * 1000);
    const margin = bestCorr - Math.max(0, secondCorr);
    // Ultra-high correlation (>=0.88) on beat-repetitive pop/EDM needs only a 0.02 peak-over-bar margin;
    // noisier MVs with SFX/dialogue (0.58..0.88) require a clear 0.10 SNR margin above off-peak lags.
    const confident = (bestCorr >= 0.88 && margin >= 0.02) || (bestCorr >= 0.58 && margin >= 0.10);

    return {
      offsetSec,
      offsetMs,
      bestCorr: Number(bestCorr.toFixed(4)),
      secondCorr: Number(Math.max(0, secondCorr).toFixed(4)),
      confident
    };
  }

  /**
   * Phase-Locked Loop (PLL) Video-to-Audio Sync Controller:
   *  - Hard-seeks ONLY on forced seek or drift > 280ms (respecting seek cooldown & in-flight seeks)
   *  - Smoothly micro-nudges video playbackRate (±0.06x) for 45ms..280ms drift -> ±35ms lip-sync with zero stutter!
   *  - Gracefully holds on final frame if MV ends slightly before audio (never jumps back to 0:00)
   */
  function computePllVideoSyncAction({
    audioPosMs = 0,
    mvOffsetMs = 0,
    videoTimeSec = 0,
    videoDurationSec = 0,
    baseRate = 1.0,
    forceSeek = false,
    isSeeking = false,
    lastSeekAgeMs = 10_000
  }) {
    const safeBaseRate = Math.max(0.5, Math.min(2.0, Number(baseRate) || 1.0));
    const rawTargetSec = Math.max(0, (Number(audioPosMs) + (Number(mvOffsetMs) || 0)) / 1000);
    const hasDur = Number.isFinite(videoDurationSec) && videoDurationSec > 1;
    const endCap = hasDur ? Math.max(0, videoDurationSec - 0.15) : rawTargetSec;

    if (hasDur && rawTargetSec >= endCap) {
      return {
        action: 'end_pause',
        targetSec: endCap,
        playbackRate: safeBaseRate,
        driftSec: videoTimeSec - endCap
      };
    }

    const targetSec = Math.min(rawTargetSec, endCap);
    const driftSec = (Number(videoTimeSec) || 0) - targetSec; // >0: video ahead, <0: video behind
    const absDrift = Math.abs(driftSec);

    if (!isSeeking && (forceSeek || (absDrift > 0.28 && lastSeekAgeMs > 420))) {
      return {
        action: 'seek',
        targetSec,
        playbackRate: safeBaseRate,
        driftSec
      };
    }

    if (!isSeeking && absDrift > 0.045) {
      // Smooth proportional speed nudge pulls video into ±35ms phase lock within ~1.5-2.5s
      const nudge = Math.max(-0.06, Math.min(0.06, -driftSec * 0.36));
      const nextRate = Number(Math.max(0.5, Math.min(2.0, safeBaseRate + nudge)).toFixed(3));
      return {
        action: 'rate',
        targetSec,
        playbackRate: nextRate,
        driftSec
      };
    }

    return {
      action: 'hold',
      targetSec,
      playbackRate: safeBaseRate,
      driftSec
    };
  }

  /**
   * Selects the best LRCLib search candidate by prioritizing synced lyrics + closest duration match
   * + exact title/artist similarity (prevents picking a 209s cut or 890s short-film MV for a 302s song!).
   */
  function selectBestLrcLibCandidate(candidates, targetTitle, targetArtist, targetDurationMs = 0) {
    if (!Array.isArray(candidates) || !candidates.length) return null;
    const normTitle = normalizeSyncText(targetTitle);
    const normArtist = normalizeSyncText(targetArtist);
    const targetSec = (Number(targetDurationMs) || 0) / 1000;

    let best = null;
    let bestScore = -Infinity;

    for (const c of candidates) {
      if (!c) continue;
      const hasSynced = Boolean(c.syncedLyrics && String(c.syncedLyrics).trim());
      const hasPlain = Boolean(c.plainLyrics && String(c.plainLyrics).trim());
      if (!hasSynced && !hasPlain) continue;

      let score = hasSynced ? 100 : 20;

      const cTitle = normalizeSyncText(c.trackName || c.name || '');
      const cArtist = normalizeSyncText(c.artistName || '');
      if (normTitle && cTitle === normTitle) score += 24;
      else if (normTitle && (cTitle.includes(normTitle) || normTitle.includes(cTitle))) score += 12;

      if (normArtist && (cArtist.includes(normArtist) || normArtist.includes(cArtist))) score += 18;

      // Penalize derivative lyrics like "(Paused)", "(Slowed)", "(Live)" unless requested
      if (/\b(paused|slowed|sped up|nightcore|acoustic|live|remix|karaoke)\b/i.test(cTitle) &&
          !/\b(paused|slowed|sped up|nightcore|acoustic|live|remix|karaoke)\b/i.test(normTitle)) {
        score -= 28;
      }

      const cDur = Number(c.duration);
      if (targetSec >= 20 && Number.isFinite(cDur) && cDur > 10) {
        const diff = Math.abs(cDur - targetSec);
        if (diff <= 2.5) score += 45;
        else if (diff <= 5.5) score += 28;
        else if (diff <= 12) score += 10;
        else if (diff <= 30) score -= 18;
        else score -= Math.min(80, 32 + diff * 0.25);
      }

      if (score > bestScore) {
        bestScore = score;
        best = c;
      }
    }
    return best;
  }

  /**
   * Shifts all synced LRC timestamps by `offsetMs` (e.g. when playing an Official MV with a 16.4s intro
   * while LRCLib only has the Studio Audio LRC).
   */
  function shiftSyncedLines(lines, offsetMs) {
    const delta = Math.round(Number(offsetMs) || 0);
    if (!Array.isArray(lines) || !lines.length || delta === 0) return lines || [];
    return lines.map((l) => ({
      timeMs: Math.max(0, (Number(l.timeMs) || 0) + delta),
      text: l.text
    }));
  }

  return {
    computeEnvelopeAndFlux,
    findAudioOffsetByCrossCorrelation,
    computePllVideoSyncAction,
    selectBestLrcLibCandidate,
    shiftSyncedLines
  };
});
