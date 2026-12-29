'use strict';

const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('auralis', {
  bootstrap: () => ipcRenderer.invoke('app:bootstrap'),
  window: {
    minimize: () => ipcRenderer.invoke('window:minimize'),
    maximize: () => ipcRenderer.invoke('window:maximize'),
    close: () => ipcRenderer.invoke('window:close'),
    isMaximized: () => ipcRenderer.invoke('window:isMaximized'),
    fullscreen: (flag) => ipcRenderer.invoke('window:fullscreen', flag),
    onMaximized: (cb) => ipcRenderer.on('window:maximized', (_e, val) => cb(val))
  },
  store: {
    save: (patch) => ipcRenderer.invoke('store:save', patch),
    saveSync: (patch) => ipcRenderer.sendSync('store:saveSync', patch),
    resetSettings: () => ipcRenderer.invoke('store:resetSettings')
  },
  ytm: {
    home: (moodQuery) => ipcRenderer.invoke('ytm:home', moodQuery),
    search: (query) => ipcRenderer.invoke('ytm:search', query),
    suggest: (input) => ipcRenderer.invoke('ytm:suggest', input),
    related: (videoId) => ipcRenderer.invoke('ytm:related', videoId),
    moodsGenres: () => ipcRenderer.invoke('ytm:moodsGenres'),
    categoryDetail: (browseId, params) => ipcRenderer.invoke('ytm:categoryDetail', browseId, params),
    playlistTracks: (browseId) => ipcRenderer.invoke('ytm:playlistTracks', browseId)
  },
  radio: {
    buildQueue: (seedTrack, existingIds = [], recentIds = [], opts = {}) =>
      ipcRenderer.invoke('radio:buildQueue', seedTrack, existingIds, recentIds, opts)
  },
  banner: {
    resolve: (track, preferTall = false) => ipcRenderer.invoke('banner:resolve', track, preferTall)
  },
  lyrics: {
    fetch: (title, artist, durationMs, videoId = null) =>
      ipcRenderer.invoke('lyrics:fetch', title, artist, durationMs, videoId)
  },
  importer: {
    run: (rawInput) => ipcRenderer.invoke('importer:run', rawInput),
    onProgress: (cb) => {
      const listener = (_e, prog) => cb(prog);
      ipcRenderer.on('importer:progress', listener);
      return () => ipcRenderer.removeListener('importer:progress', listener);
    }
  },
  local: {
    pickFolder: () => ipcRenderer.invoke('local:pickFolder'),
    scan: (folders) => ipcRenderer.invoke('local:scan', folders)
  },
  profile: {
    pickAvatar: () => ipcRenderer.invoke('profile:pickAvatar')
  },
  backup: {
    exportJson: () => ipcRenderer.invoke('backup:export'),
    importJson: () => ipcRenderer.invoke('backup:import')
  },
  cache: {
    stats: () => ipcRenderer.invoke('cache:stats'),
    clear: () => ipcRenderer.invoke('cache:clear')
  },
  connect: {
    toggle: (enabled) => ipcRenderer.invoke('connect:toggle', enabled),
    status: () => ipcRenderer.invoke('connect:status'),
    syncState: (st) => ipcRenderer.invoke('connect:syncState', st),
    onCommand: (cb) => ipcRenderer.on('connect:command', (_e, cmd) => cb(cmd))
  },
  updater: {
    check: () => ipcRenderer.invoke('updater:check'),
    downloadAndInstall: (updateInfo) => ipcRenderer.invoke('updater:downloadAndInstall', updateInfo),
    onProgress: (cb) => {
      const listener = (_e, prog) => cb(prog);
      ipcRenderer.on('updater:progress', listener);
      return () => ipcRenderer.removeListener('updater:progress', listener);
    }
  },
  shell: {
    openExternal: (url) => ipcRenderer.invoke('shell:openExternal', url)
  }
});
