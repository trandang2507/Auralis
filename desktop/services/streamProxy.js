'use strict';

const http = require('http');
const fs = require('fs');
const path = require('path');

const BOUNDED_CHUNK_BYTES = 512 * 1024; // 512 KB — safely under YouTube CDN's 1 MB bounded-Range ceiling!

const LOCAL_MIME_TYPES = {
  '.mp3': 'audio/mpeg',
  '.flac': 'audio/flac',
  '.wav': 'audio/wav',
  '.m4a': 'audio/mp4',
  '.aac': 'audio/aac',
  '.ogg': 'audio/ogg',
  '.opus': 'audio/opus',
  '.webm': 'audio/webm'
};

function parseHttpRange(rangeHeader) {
  if (!rangeHeader || typeof rangeHeader !== 'string') return null;
  const m = rangeHeader.match(/bytes=(\d+)-(\d*)/i);
  if (!m) return null;
  const start = Number.parseInt(m[1], 10);
  const end = m[2] ? Number.parseInt(m[2], 10) : null;
  if (!Number.isFinite(start) || start < 0) return null;
  if (end !== null && (!Number.isFinite(end) || end < start)) return null;
  return { start, end };
}

function parseTotalFromContentRange(headerVal) {
  if (!headerVal || typeof headerVal !== 'string') return null;
  const m = headerVal.match(/bytes\s+\d+-\d+\/(\d+)/i);
  if (!m) return null;
  const total = Number.parseInt(m[1], 10);
  return Number.isFinite(total) && total > 0 ? total : null;
}

function extractYouTubeThumbVideoId(url) {
  if (!url || typeof url !== 'string') return null;
  const m = url.match(/^https?:\/\/(?:i\d?\.ytimg\.com|img\.youtube\.com)\/vi(?:_webp)?\/([A-Za-z0-9_-]{11})\//i);
  return m ? m[1] : null;
}

function buildYouTubeHdThumbCandidates(targetUrl) {
  const vid = extractYouTubeThumbVideoId(targetUrl);
  if (!vid) return [targetUrl];
  if (/\/maxresdefault\.(?:jpg|webp)/i.test(targetUrl)) return [targetUrl];
  return [
    `https://i.ytimg.com/vi/${vid}/maxresdefault.jpg`,
    `https://i.ytimg.com/vi/${vid}/sddefault.jpg`,
    targetUrl
  ];
}

/**
 * Localhost HTTP proxy that:
 *  - Translates Chromium's open-ended (`Range: bytes=0-`) or no-Range requests into seamless
 *    512 KB bounded-Range upstream chunks so YouTube CDN NEVER returns 403 Forbidden!
 *  - Automatically fails over across healthy YouTube clients when an upstream chunk hits 403/410
 *  - Emits CORS Access-Control-Allow-Origin: * so Web Audio 6-Band EQ & live FFT work taint-free
 *  - Streams local Windows audio files with full 206 Partial Content seeking
 */
class StreamProxyServer {
  constructor(ytmClient) {
    this.ytmClient = ytmClient;
    this.server = null;
    this.port = 0;
    this.ytThumbUpgradeCache = new Map();
  }

  async start() {
    if (this.server) return this.port;
    this.server = http.createServer((req, res) => {
      this.handleRequest(req, res).catch(() => {
        if (!res.headersSent) res.writeHead(502);
        if (!res.writableEnded) res.end();
      });
    });
    await new Promise((resolve, reject) => {
      this.server.once('error', reject);
      this.server.listen(0, '127.0.0.1', () => {
        this.port = this.server.address().port;
        resolve();
      });
    });
    return this.port;
  }

  stop() {
    if (this.server) {
      this.server.close();
      this.server = null;
    }
  }

  getBaseUrl() {
    return `http://127.0.0.1:${this.port}`;
  }

  async handleRequest(req, res) {
    res.setHeader('Access-Control-Allow-Origin', '*');
    res.setHeader('Access-Control-Allow-Methods', 'GET, HEAD, OPTIONS');
    res.setHeader('Access-Control-Allow-Headers', 'Range, Content-Type');
    res.setHeader('Access-Control-Expose-Headers', 'Content-Length, Content-Range, Accept-Ranges, Content-Type');

    if (req.method === 'OPTIONS') {
      res.writeHead(204);
      res.end();
      return;
    }

    const urlObj = new URL(req.url, this.getBaseUrl());
    const pathname = urlObj.pathname;

    if (pathname === '/stream/audio') {
      const videoId = urlObj.searchParams.get('id');
      const quality = Number.parseInt(urlObj.searchParams.get('q') || '256', 10) || 256;
      const forceRefresh = urlObj.searchParams.get('retry') === '1';
      if (forceRefresh && typeof this.ytmClient.reportPlaybackFailure === 'function') {
        this.ytmClient.reportPlaybackFailure(videoId);
      }
      const stream = await this.ytmClient.resolveAudioStream(videoId, quality, { forceProbe: forceRefresh });
      if (!stream) {
        res.writeHead(404);
        res.end('Stream not found');
        return;
      }
      await this.pipeBoundedRemote(req, res, {
        initialStream: stream,
        fallbackMime: stream.mimeType || 'audio/mp4',
        onRecover: async (failedStream, { midStream } = {}) => {
          if (typeof this.ytmClient.reportPlaybackFailure === 'function') {
            this.ytmClient.reportPlaybackFailure(videoId, failedStream?.clientName || null);
          }
          return this.ytmClient.resolveAudioStream(videoId, quality, {
            forceProbe: true,
            preferredItag: midStream && failedStream?.itag ? failedStream.itag : null
          });
        }
      });
      return;
    }

    if (pathname === '/stream/video') {
      const target = urlObj.searchParams.get('url');
      const ua = urlObj.searchParams.get('ua') || 'Mozilla/5.0';
      const vid = urlObj.searchParams.get('vid') || '';
      const clenParam = Number.parseInt(urlObj.searchParams.get('clen') || '0', 10) || null;
      const mimeParam = /^video\/(mp4|webm)/i.test(urlObj.searchParams.get('mime') || '')
        ? urlObj.searchParams.get('mime').toLowerCase()
        : 'video/mp4';
      if (!target || !/^https?:\/\//i.test(target)) {
        res.writeHead(400);
        res.end();
        return;
      }
      await this.pipeBoundedRemote(req, res, {
        initialStream: { url: target, userAgent: ua, mimeType: mimeParam, contentLength: clenParam },
        fallbackMime: mimeParam,
        onRecover:
          vid.length === 11 && typeof this.ytmClient?.resolveVideoBackdrop === 'function'
            ? async (failedStream) => {
                if (typeof this.ytmClient.reportPlaybackFailure === 'function') {
                  this.ytmClient.reportPlaybackFailure(vid, failedStream?.clientName || null);
                }
                return this.ytmClient.resolveVideoBackdrop(vid, { forceRefresh: true });
              }
            : null
      });
      return;
    }

    if (pathname === '/stream/local') {
      const filePath = urlObj.searchParams.get('path');
      if (!filePath || !fs.existsSync(filePath)) {
        res.writeHead(404);
        res.end('File not found');
        return;
      }
      const stat = fs.statSync(filePath);
      const ext = path.extname(filePath).toLowerCase();
      const mime = LOCAL_MIME_TYPES[ext] || 'application/octet-stream';
      const range = req.headers.range;
      if (range) {
        const parts = range.replace(/bytes=/, '').split('-');
        const start = Number.parseInt(parts[0], 10) || 0;
        const end = parts[1] ? Number.parseInt(parts[1], 10) : stat.size - 1;
        const clampedEnd = Math.min(end, stat.size - 1);
        const chunkSize = clampedEnd - start + 1;
        res.writeHead(206, {
          'Content-Range': `bytes ${start}-${clampedEnd}/${stat.size}`,
          'Accept-Ranges': 'bytes',
          'Content-Length': chunkSize,
          'Content-Type': mime
        });
        fs.createReadStream(filePath, { start, end: clampedEnd }).pipe(res);
      } else {
        res.writeHead(200, {
          'Content-Length': stat.size,
          'Accept-Ranges': 'bytes',
          'Content-Type': mime
        });
        fs.createReadStream(filePath).pipe(res);
      }
      return;
    }

    if (pathname === '/stream/art') {
      const target = urlObj.searchParams.get('url');
      if (!target || !/^https?:\/\//i.test(target)) {
        res.writeHead(400);
        res.end();
        return;
      }
      const ytVid = extractYouTubeThumbVideoId(target);
      const cachedUpgrade = ytVid ? this.ytThumbUpgradeCache.get(ytVid) : null;
      const candidates = cachedUpgrade
        ? [cachedUpgrade, target]
        : buildYouTubeHdThumbCandidates(target);

      let bestBuf = null;
      let bestType = 'image/jpeg';
      let lastStatus = 404;

      for (let i = 0; i < candidates.length; i++) {
        const candUrl = candidates[i];
        const isLast = i === candidates.length - 1;
        const resp = await fetch(candUrl, { headers: { 'User-Agent': 'Mozilla/5.0' } }).catch(() => null);
        if (!resp) continue;
        lastStatus = resp.status;
        if (!resp.ok) continue;
        const buf = Buffer.from(await resp.arrayBuffer());
        // Skip YouTube's tiny ~1KB 120x90 grey missing-thumbnail placeholder on maxres/sd probes
        if (!isLast && buf.length < 4096) continue;
        bestBuf = buf;
        bestType = resp.headers.get('content-type') || 'image/jpeg';
        if (ytVid && !cachedUpgrade) {
          if (this.ytThumbUpgradeCache.size > 256) this.ytThumbUpgradeCache.clear();
          this.ytThumbUpgradeCache.set(ytVid, candUrl);
        }
        break;
      }

      if (!bestBuf) {
        res.writeHead(lastStatus);
        res.end();
        return;
      }
      res.writeHead(200, {
        'Content-Type': bestType,
        'Cache-Control': 'public, max-age=86400',
        'Content-Length': bestBuf.length
      });
      res.end(bestBuf);
      return;
    }

    res.writeHead(404);
    res.end();
  }

  /**
   * Streams remote media in bounded <= 512 KB Range chunks so Chromium `<audio>`/`<video>`
   * open-ended (`Range: bytes=0-`) or full GET requests never trip YouTube CDN's 403 wall,
   * with transparent client failover on 403/410 mid-stream or on first byte.
   */
  async pipeBoundedRemote(req, res, { initialStream, fallbackMime, onRecover }) {
    let activeStream = initialStream;
    let clientClosed = false;
    let activeCtrl = null;

    const abortUpstream = () => {
      clientClosed = true;
      try { activeCtrl?.abort(); } catch { /* ignore */ }
    };
    req.on('aborted', abortUpstream);
    res.on('close', () => {
      if (!res.writableEnded) abortUpstream();
    });

    const parsedRange = parseHttpRange(req.headers.range);
    const hadRangeHeader = Boolean(parsedRange);
    const reqStart = parsedRange ? parsedRange.start : 0;
    let totalLength = Number(activeStream.contentLength) > 0 ? Number(activeStream.contentLength) : null;

    const canSwapMidStream = (prevStream, nextStream, midStream) => {
      if (!nextStream || !nextStream.url) return false;
      if (!midStream) return true;
      if (prevStream?.itag && nextStream.itag && prevStream.itag !== nextStream.itag) return false;
      if (prevStream?.mimeType && nextStream.mimeType && prevStream.mimeType !== nextStream.mimeType) return false;
      if (totalLength && nextStream.contentLength && Number(nextStream.contentLength) !== totalLength) return false;
      return true;
    };

    const fetchChunkWithRecovery = async (chunkStart, chunkEnd, maxRecoveries = 2, midStream = false) => {
      let sameUrlRetried = false;
      for (let attempt = 0; attempt <= maxRecoveries; attempt++) {
        if (clientClosed) return null;
        activeCtrl = new AbortController();
        const chunkTimer = setTimeout(() => {
          try { activeCtrl?.abort(); } catch { /* ignore */ }
        }, 12000);
        const rangeStr = `bytes=${chunkStart}-${chunkEnd}`;
        try {
          const resp = await fetch(activeStream.url, {
            method: 'GET',
            headers: {
              'User-Agent': activeStream.userAgent || 'Mozilla/5.0',
              Range: rangeStr
            },
            signal: activeCtrl.signal
          });
          clearTimeout(chunkTimer);
          if (resp.status === 206 || resp.status === 200) {
            return resp;
          }
          resp.body?.cancel?.().catch?.(() => {});
          if (resp.status >= 500 && !sameUrlRetried) {
            sameUrlRetried = true;
            attempt--;
            continue;
          }
          if ((resp.status === 403 || resp.status === 410 || resp.status === 404 || resp.status >= 500) &&
              typeof onRecover === 'function' && attempt < maxRecoveries) {
            const fresh = await onRecover(activeStream, { midStream });
            if (canSwapMidStream(activeStream, fresh, midStream)) {
              activeStream = fresh;
              sameUrlRetried = false;
              if (!midStream && Number(fresh.contentLength) > 0) totalLength = Number(fresh.contentLength);
              continue;
            }
          }
          return resp;
        } catch {
          clearTimeout(chunkTimer);
          if (clientClosed) return null;
          if (!sameUrlRetried) {
            sameUrlRetried = true;
            attempt--;
            continue;
          }
          if (typeof onRecover === 'function' && attempt < maxRecoveries) {
            const fresh = await onRecover(activeStream, { midStream });
            if (canSwapMidStream(activeStream, fresh, midStream)) {
              activeStream = fresh;
              sameUrlRetried = false;
              if (!midStream && Number(fresh.contentLength) > 0) totalLength = Number(fresh.contentLength);
              continue;
            }
          }
          return null;
        }
      }
      return null;
    };

    const writeWithBackpressure = async (buf) => {
      if (clientClosed || res.writableEnded || res.destroyed) return false;
      const ok = res.write(buf);
      if (!ok && !clientClosed && !res.destroyed) {
        await new Promise((resolve) => {
          const done = () => {
            res.off('drain', done);
            res.off('close', done);
            res.off('error', done);
            resolve();
          };
          res.once('drain', done);
          res.once('close', done);
          res.once('error', done);
        });
      }
      return !clientClosed && !res.destroyed && !res.writableEnded;
    };

    // Fast HEAD response using a 1-byte bounded probe
    if (req.method === 'HEAD') {
      const probe = await fetchChunkWithRecovery(0, 0, 2);
      if (!probe || (probe.status !== 206 && probe.status !== 200)) {
        res.writeHead(probe?.status || 502);
        res.end();
        return;
      }
      probe.body?.cancel?.().catch?.(() => {});
      const detectedTotal = parseTotalFromContentRange(probe.headers.get('content-range')) || totalLength;
      const outHeaders = {
        'Content-Type': probe.headers.get('content-type') || fallbackMime,
        'Accept-Ranges': 'bytes'
      };
      if (detectedTotal) outHeaders['Content-Length'] = detectedTotal;
      res.writeHead(200, outHeaders);
      res.end();
      return;
    }

    // Fetch first bounded chunk (<= 512 KB)
    const firstChunkMax = totalLength ? Math.min(reqStart + BOUNDED_CHUNK_BYTES - 1, totalLength - 1) : reqStart + BOUNDED_CHUNK_BYTES - 1;
    const firstChunkEnd = parsedRange?.end !== null && parsedRange?.end !== undefined
      ? Math.min(parsedRange.end, firstChunkMax)
      : firstChunkMax;

    const firstResp = await fetchChunkWithRecovery(reqStart, Math.max(reqStart, firstChunkEnd), 2);
    if (clientClosed) return;
    if (!firstResp || (firstResp.status !== 206 && firstResp.status !== 200)) {
      if (!res.headersSent) res.writeHead(firstResp?.status || 502);
      if (!res.writableEnded) res.end();
      return;
    }

    const contentType = firstResp.headers.get('content-type') || fallbackMime;
    const crTotal = parseTotalFromContentRange(firstResp.headers.get('content-range'));
    if (crTotal) totalLength = crTotal;
    else if (firstResp.status === 200) {
      const cl = Number.parseInt(firstResp.headers.get('content-length') || '0', 10);
      if (cl > 0) totalLength = cl;
    }

    // If upstream ignored Range and returned 200 full body, just pipe it straight through
    if (firstResp.status === 200) {
      const outHeaders = { 'Content-Type': contentType, 'Accept-Ranges': 'bytes' };
      if (totalLength) outHeaders['Content-Length'] = totalLength;
      res.writeHead(200, outHeaders);
      const reader = firstResp.body?.getReader?.();
      if (reader) {
        try {
          while (!clientClosed) {
            const { done, value } = await reader.read();
            if (done) break;
            if (!(await writeWithBackpressure(Buffer.from(value)))) break;
          }
        } catch { /* aborted */ } finally {
          reader.cancel?.().catch?.(() => {});
        }
      }
      if (!res.writableEnded) res.end();
      return;
    }

    const finalEnd = totalLength
      ? (parsedRange?.end !== null && parsedRange?.end !== undefined
          ? Math.min(parsedRange.end, totalLength - 1)
          : totalLength - 1)
      : firstChunkEnd;

    if (totalLength && reqStart >= totalLength) {
      res.writeHead(416, { 'Content-Range': `bytes */${totalLength}` });
      res.end();
      return;
    }

    const totalToSend = finalEnd - reqStart + 1;
    const outHeaders = {
      'Content-Type': contentType,
      'Accept-Ranges': 'bytes',
      'Content-Length': totalToSend
    };
    if (hadRangeHeader && totalLength) {
      outHeaders['Content-Range'] = `bytes ${reqStart}-${finalEnd}/${totalLength}`;
      res.writeHead(206, outHeaders);
    } else {
      res.writeHead(200, outHeaders);
    }

    let cursor = reqStart;
    const pipeReader = async (resp) => {
      const reader = resp.body?.getReader?.();
      if (!reader) return 0;
      let written = 0;
      try {
        while (!clientClosed) {
          const { done, value } = await reader.read();
          if (done) break;
          const chunk = Buffer.from(value);
          written += chunk.length;
          if (!(await writeWithBackpressure(chunk))) break;
        }
      } catch {
        // client aborted or upstream reset
      } finally {
        reader.cancel?.().catch?.(() => {});
      }
      return written;
    };

    try {
      const gotFirst = await pipeReader(firstResp);
      cursor += gotFirst;

      let zeroByteRetries = 0;
      while (!clientClosed && cursor <= finalEnd) {
        const nextEnd = Math.min(cursor + BOUNDED_CHUNK_BYTES - 1, finalEnd);
        const nextResp = await fetchChunkWithRecovery(cursor, nextEnd, 2, true);
        if (!nextResp || (nextResp.status !== 206 && nextResp.status !== 200)) break;
        const got = await pipeReader(nextResp);
        if (got <= 0) {
          zeroByteRetries++;
          if (zeroByteRetries > 2) break;
          continue;
        }
        zeroByteRetries = 0;
        cursor += got;
      }
    } finally {
      if (!clientClosed && cursor <= finalEnd && !res.destroyed) {
        res.destroy();
      } else if (!res.writableEnded) {
        res.end();
      }
    }
  }
}

module.exports = {
  StreamProxyServer,
  BOUNDED_CHUNK_BYTES,
  parseHttpRange,
  parseTotalFromContentRange,
  extractYouTubeThumbVideoId,
  buildYouTubeHdThumbCandidates
};
