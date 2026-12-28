'use strict';

const path = require('path');
const os = require('os');

const ALLOWED_INITIAL_VIEWS = new Set(['home', 'search', 'library', 'local', 'settings', 'cinema', 'cinema-glass']);

function getCliArg(prefix, argv = process.argv) {
  if (!Array.isArray(argv)) return null;
  const found = argv.find((a) => typeof a === 'string' && a.startsWith(prefix));
  return found ? found.slice(prefix.length) : null;
}

function stripOuterQuotes(value) {
  const s = String(value || '').trim();
  if (s.length >= 2 && ((s.startsWith('"') && s.endsWith('"')) || (s.startsWith("'") && s.endsWith("'")))) {
    return s.slice(1, -1).trim();
  }
  return s;
}

function normalizeForCompare(p) {
  return path.resolve(p).replace(/[\\/]+$/, '').toLowerCase();
}

function isProtectedDirectory(dirPath, homeDir) {
  const normDir = normalizeForCompare(dirPath);
  const parsed = path.parse(path.resolve(dirPath));
  const normRoot = parsed.root.replace(/[\\/]+$/, '').toLowerCase();

  if (!normDir || normDir === normRoot) {
    return 'drive_root_forbidden';
  }

  if (homeDir) {
    const resolvedHome = path.resolve(homeDir);
    const usersRoot = normalizeForCompare(path.dirname(resolvedHome));
    if (usersRoot && normDir === usersRoot) {
      return 'users_root_forbidden';
    }
  }

  const winSystemRoots = [
    path.join(parsed.root, 'Windows'),
    path.join(parsed.root, 'Program Files'),
    path.join(parsed.root, 'Program Files (x86)'),
    path.join(parsed.root, 'ProgramData')
  ].map(normalizeForCompare);

  for (const sysRoot of winSystemRoots) {
    if (normDir === sysRoot || normDir.startsWith(`${sysRoot}${path.sep}`)) {
      return 'system_dir_forbidden';
    }
  }

  return null;
}

/**
 * Strictly validates the dev-only UI screenshot output path so unquoted PowerShell
 * whitespace splitting (e.g. `C:\Users\D A N G\...` -> `C:\Users\D`) can NEVER write
 * stray files to `C:\Users\`, drive roots, or system directories, and packaged
 * production builds never execute screenshot capture at all.
 */
function resolveValidatedScreenshotPath({
  argv = process.argv,
  env = process.env,
  isPackaged = false,
  homeDir = os.homedir()
} = {}) {
  if (isPackaged) {
    return { path: null, rejectedRaw: null, reason: 'disabled_in_packaged_build', source: null };
  }

  const envRaw = typeof env?.AURALIS_SCREENSHOT_PATH === 'string' ? env.AURALIS_SCREENSHOT_PATH.trim() : '';
  const cliRaw = getCliArg('--capture-screenshot=', argv);
  const source = envRaw ? 'env' : cliRaw !== null ? 'cli' : null;
  const raw = envRaw || (cliRaw !== null ? cliRaw.trim() : '');

  if (!source) {
    return { path: null, rejectedRaw: null, reason: null, source: null };
  }

  const cleaned = stripOuterQuotes(raw);
  if (!cleaned || /[\0\r\n]/.test(cleaned)) {
    return { path: null, rejectedRaw: raw || '(empty)', reason: 'empty_or_control_chars', source };
  }

  const resolved = path.resolve(cleaned);
  const baseName = path.basename(resolved);
  const ext = path.extname(baseName).toLowerCase();
  if (ext !== '.png' || baseName.toLowerCase() === '.png') {
    return { path: null, rejectedRaw: raw, reason: 'must_end_with_png', source };
  }

  const parentDir = path.dirname(resolved);
  const protectedReason = isProtectedDirectory(parentDir, homeDir);
  if (protectedReason) {
    return { path: null, rejectedRaw: raw, reason: protectedReason, source };
  }

  return { path: resolved, rejectedRaw: null, reason: null, source };
}

function resolveInitialView(argv = process.argv, isPackaged = false) {
  if (isPackaged) return 'home';
  const raw = String(getCliArg('--initial-view=', argv) || '').trim().toLowerCase();
  return ALLOWED_INITIAL_VIEWS.has(raw) ? raw : 'home';
}

module.exports = {
  getCliArg,
  resolveValidatedScreenshotPath,
  resolveInitialView,
  isProtectedDirectory
};
