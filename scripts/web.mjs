#!/usr/bin/env node
// Builds the portal (web/, a git submodule of app.americanheritage.org) for
// the app. The portal is used exactly as the website ships it: same source,
// same `next build` static export. Tauri then bundles web/out.
//
//   node scripts/web.mjs sync    pull the latest portal main into web/
//   node scripts/web.mjs dev     next dev on :3000 (Tauri's beforeDevCommand)
//   node scripts/web.mjs build   next build -> web/out (Tauri's beforeBuildCommand)

import { spawnSync, spawn } from 'node:child_process'
import { createHash } from 'node:crypto'
import { existsSync, readFileSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = join(dirname(fileURLToPath(import.meta.url)), '..')
const web = join(root, 'web')

function run(cmd, args, opts = {}) {
  const r = spawnSync(cmd, args, { stdio: 'inherit', ...opts })
  if (r.status !== 0) process.exit(r.status ?? 1)
}

function git(args, cwd = root) {
  return spawnSync('git', args, { cwd, encoding: 'utf8' }).stdout.trim()
}

/** web.env values, with anything already in the environment taking priority. */
function webEnv() {
  const env = {}
  for (const line of readFileSync(join(root, 'web.env'), 'utf8').split('\n')) {
    const m = line.match(/^\s*([A-Z0-9_]+)\s*=\s*(.*?)\s*$/)
    if (m) env[m[1]] = m[2]
  }
  return { ...env, ...process.env }
}

function ensureCheckout() {
  if (!existsSync(join(web, 'package.json'))) {
    console.log('[web] checking out the portal submodule')
    run('git', ['submodule', 'update', '--init', 'web'], { cwd: root })
  }
}

/** npm ci only when the portal's lockfile changed since the last install. */
function ensureDeps() {
  const lock = readFileSync(join(web, 'package-lock.json'))
  const sha = createHash('sha256').update(lock).digest('hex')
  const stamp = join(web, 'node_modules', '.ahs-app-lock-sha')
  if (existsSync(stamp) && readFileSync(stamp, 'utf8') === sha) return
  console.log('[web] installing portal dependencies (npm ci)')
  run('npm', ['ci', '--no-audit', '--no-fund'], { cwd: web })
  writeFileSync(stamp, sha)
}

function describe() {
  const dirty = git(['status', '--porcelain'], web) !== ''
  return `${git(['log', '-1', '--format=%h %s'], web)}${dirty ? '  (with local changes)' : ''}`
}

const next = join(web, 'node_modules', '.bin', 'next')
const command = process.argv[2]

if (command === 'sync') {
  ensureCheckout()
  const before = git(['rev-parse', 'HEAD'], web)
  run('git', ['submodule', 'update', '--init', '--remote', 'web'], { cwd: root })
  const after = git(['rev-parse', 'HEAD'], web)
  if (before === after) {
    console.log(`[web] already up to date: ${describe()}`)
  } else {
    console.log(`\n[web] portal updated ${before.slice(0, 7)} -> ${after.slice(0, 7)}:\n`)
    console.log(git(['log', '--oneline', `${before}..${after}`], web))
    console.log('\nCommit the new web/ pointer to record which portal version this app build ships.')
  }
} else if (command === 'dev') {
  ensureCheckout()
  ensureDeps()
  console.log(`[web] portal: ${describe()}`)
  // Phones and emulators reach the dev server over the LAN (`tauri android/ios dev`).
  const host = process.env.TAURI_DEV_HOST ? ['-H', '0.0.0.0'] : []
  const child = spawn(next, ['dev', '-p', '3000', ...host], { cwd: web, env: webEnv(), stdio: 'inherit' })
  for (const sig of ['SIGINT', 'SIGTERM']) process.on(sig, () => child.kill(sig))
  child.on('exit', (code) => process.exit(code ?? 0))
} else if (command === 'build') {
  ensureCheckout()
  ensureDeps()
  console.log(`[web] building portal: ${describe()}`)
  run(next, ['build'], { cwd: web, env: webEnv() })
  if (!existsSync(join(web, 'out', 'index.html'))) {
    console.error('[web] web/out/index.html is missing; is next.config still `output: "export"`?')
    process.exit(1)
  }
} else {
  console.error('usage: node scripts/web.mjs <sync|dev|build>')
  process.exit(2)
}
