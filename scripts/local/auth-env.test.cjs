const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawnSync } = require('node:child_process');
require('./compose-apps.cases.cjs');
const command = path.join(__dirname, 'auth-env.cjs');
const run = (args, env = process.env) =>
  spawnSync(process.execPath, [command, ...args], { env, encoding: 'utf8' });

test('전체 앱 실행은 인증 묶음을 전달하고 무관한 토큰 제거와 종료 코드를 유지한다', () => {
  const temp = fs.mkdtempSync(path.join(os.tmpdir(), 'apps-auth-env-test-'));
  const dest = path.join(temp, 'keys');
  try {
    assert.equal(run(['create', '--access-ttl', 'PT15M', '--refresh-ttl', 'P1D', '--out', dest]).status, 0);
    const envPath = path.join(dest, 'env.json');
    const child = run([
      'exec', 'apps', '--env', envPath, '--', process.execPath, '-e', `
      const a = require('node:assert/strict');
      const expected = JSON.parse(require('node:fs').readFileSync(process.argv[1], 'utf8')).env;
      for (const [name, value] of Object.entries(expected)) a.ok(process.env[name] === value, name);
      a.equal(process.env.UNRELATED_SERVICE_TOKEN, undefined);
      a.ok(process.env.POSTGRES_PASSWORD === 'fixture-db-password');
      `, envPath,
    ], { ...process.env, UNRELATED_SERVICE_TOKEN: 'ambient-other-token', POSTGRES_PASSWORD: 'fixture-db-password' });
    assert.equal(child.status, 0, child.stderr);
    assert.equal(child.stdout, '');
    assert.equal(run(['exec', 'apps', '--env', envPath, '--', process.execPath, '-e', 'process.exit(23)']).status, 23);
  } finally {
    fs.rmSync(temp, { recursive: true, force: true });
  }
});

test('로컬 키가 일치하고 TTL 누락·오류와 인증정보 덮어쓰기는 거부한다', () => {
  const temp = fs.mkdtempSync(path.join(os.tmpdir(), 'p2-auth-env-test-'));
  const dest = path.join(temp, 'keys');
  try {
    for (const ttl of [undefined, 'P1DT', 'PT', 'P0D']) {
      const args = ttl ? ['--access-ttl', ttl, '--refresh-ttl', 'P30D'] : [];
      assert.equal(run(['create', ...args, '--out', dest]).status, 1);
      assert.equal(fs.existsSync(dest), false);
    }
    const args = ['create', '--access-ttl', 'PT15M', '--refresh-ttl', 'P30D', '--out', dest];
    assert.equal(run(args).status, 0);
    const envPath = path.join(dest, 'env.json');
    const saved = fs.readFileSync(envPath, 'utf8');
    const { env } = JSON.parse(saved);
    const jwk = JSON.parse(fs.readFileSync(env.MEMBER_JWT_PUBLIC_KEY_SET_LOCATION.slice(5)))
      .keys[0];
    const pem = fs.readFileSync(env.MEMBER_JWT_PRIVATE_KEY_LOCATION.slice(5));
    const payload = Buffer.from('local verifier test');
    assert.ok(
      crypto.verify(
        'sha256',
        payload,
        crypto.createPublicKey({ key: jwk, format: 'jwk' }),
        crypto.sign('sha256', payload, pem),
      ),
    );
    assert.equal(jwk.kid, env.MEMBER_JWT_KEY_ID);
    assert.equal(fs.statSync(envPath).mode & 0o777, 0o600);
    assert.equal(fs.statSync(dest).mode & 0o777, 0o700);
    const tokens = Object.entries(env)
      .filter(([key]) => key.endsWith('_SERVICE_TOKEN'))
      .map(([, value]) => value);
    assert.equal(new Set(tokens).size, 6);
    assert.equal(env.MEMBER_SESSION_BASE_URL, 'http://localhost:8081');
    assert.equal(run(args).status, 1);
    assert.equal(fs.readFileSync(envPath, 'utf8'), saved);
    // 부모 프로세스에 이미 있던 인증정보도 다른 서비스의 자식 프로세스에 전달되면 안 된다.
    const child = run(
      [
        'exec',
        'commercecore',
        '--env',
        envPath,
        '--',
        process.execPath,
        '-e',
        `
      const a=require('node:assert/strict');
      for (const key of ['MEMBER_JWT_PRIVATE_KEY_LOCATION','MEMBER_JWT_KEY_ID','MEMBER_ACCESS_TOKEN_TTL','MEMBER_REFRESH_TOKEN_TTL','UNUSED_CATALOG_SERVICE_TOKEN','CATALOG_MEMBER_SERVICE_TOKEN','LIVE_MEMBER_SERVICE_TOKEN']) a.equal(process.env[key],undefined);
      for (const key of ['MEMBER_JWT_PUBLIC_KEY_SET_LOCATION','MEMBER_SESSION_BASE_URL','COMMERCECORE_MEMBER_SERVICE_TOKEN','COMMERCECORE_PAYMENT_SERVICE_TOKEN','CATALOG_COMMERCECORE_SERVICE_TOKEN','COMMERCECORE_CATALOG_SERVICE_TOKEN']) a.ok(process.env[key]);
    `,
      ],
      {
        ...process.env,
        MEMBER_JWT_PRIVATE_KEY_LOCATION: 'ambient-private-secret',
        UNUSED_CATALOG_SERVICE_TOKEN: 'ambient-other-service-secret',
        CATALOG_MEMBER_SERVICE_TOKEN: 'ambient-member-caller-secret',
      },
    );
    assert.equal(child.status, 0, child.stderr);
    const member = run(
      [
        'exec',
        'member',
        '--env',
        envPath,
        '--',
        process.execPath,
        '-e',
        `
      const a=require('node:assert/strict');
      for (const key of ['MEMBER_SESSION_BASE_URL','CATALOG_COMMERCECORE_SERVICE_TOKEN','COMMERCECORE_CATALOG_SERVICE_TOKEN','COMMERCECORE_PAYMENT_SERVICE_TOKEN','UNUSED_CATALOG_SERVICE_TOKEN','LIVE_COMMERCECORE_SERVICE_TOKEN']) a.equal(process.env[key],undefined);
      for (const key of ['MEMBER_JWT_PRIVATE_KEY_LOCATION','CATALOG_MEMBER_SERVICE_TOKEN','COMMERCECORE_MEMBER_SERVICE_TOKEN']) a.ok(process.env[key]);
    `,
      ],
      {
        ...process.env,
        MEMBER_SESSION_BASE_URL: 'http://untrusted.invalid',
        CATALOG_COMMERCECORE_SERVICE_TOKEN: 'ambient-other-target-secret',
      },
    );
    assert.equal(member.status, 0, member.stderr);
    const catalog = run(['exec','catalog','--env',envPath,'--',process.execPath,'-e', `
      const a=require('node:assert/strict');
      for (const key of ['CATALOG_COMMERCECORE_SERVICE_TOKEN','COMMERCECORE_CATALOG_SERVICE_TOKEN']) a.ok(process.env[key]);
      a.equal(process.env.COMMERCECORE_PAYMENT_SERVICE_TOKEN,undefined);
    `]);
    assert.equal(catalog.status, 0, catalog.stderr);
    const notification = run(['exec','notification','--env',envPath,'--',process.execPath,'-e', `
      const a=require('node:assert/strict');
      a.ok(process.env.NOTIFICATION_MEMBER_SERVICE_TOKEN);
      a.ok(process.env.MEMBER_SESSION_BASE_URL);
      a.ok(process.env.MEMBER_JWT_PUBLIC_KEY_SET_LOCATION);
      for (const key of ['MEMBER_JWT_PRIVATE_KEY_LOCATION','CATALOG_MEMBER_SERVICE_TOKEN','COMMERCECORE_MEMBER_SERVICE_TOKEN','LIVE_MEMBER_SERVICE_TOKEN']) a.equal(process.env[key],undefined);
    `]);
    assert.equal(notification.status, 0, notification.stderr);
  } finally {
    fs.rmSync(temp, { recursive: true, force: true });
  }
});

test('잘못된 인증정보 JSON 원문은 진단 출력에 포함하지 않는다', () => {
  const temp = fs.mkdtempSync(path.join(os.tmpdir(), 'p2-auth-env-invalid-'));
  try {
    const file = path.join(temp, 'env.json');
    fs.writeFileSync(file, '{"secret":"sensitive-config-fragment",BROKEN}', { mode: 0o600 });
    const result = run([
      'exec',
      'commercecore',
      '--env',
      file,
      '--',
      process.execPath,
      '-e',
      'process.exit(99)',
    ]);
    assert.equal(result.status, 1);
    assert.equal(result.stderr.trim(), '로컬 인증정보 설정을 읽거나 해석할 수 없습니다');
    assert.equal(result.stdout, '');
  } finally {
    fs.rmSync(temp, { recursive: true, force: true });
  }
});

test('회원 인증 서버 주소를 명시하며 주소에 포함된 인증정보는 거부한다', () => {
  const temp = fs.mkdtempSync(path.join(os.tmpdir(), 'p2-auth-env-url-'));
  try {
    const dest = path.join(temp, 'keys');
    for (const url of [
      'file:///tmp/auth',
      'http://name:secret@localhost:8081',
      'http://localhost:8081/internal',
    ]) {
      const result = run([
        'create',
        '--access-ttl',
        'PT15M',
        '--refresh-ttl',
        'P30D',
        '--member-url',
        url,
        '--out',
        dest,
      ]);
      assert.equal(result.status, 1);
      assert.equal(fs.existsSync(dest), false);
      assert.equal(result.stderr.includes('name:secret'), false);
    }
    assert.equal(
      run([
        'create',
        '--access-ttl',
        'PT15M',
        '--refresh-ttl',
        'P30D',
        '--member-url',
        'http://member:8080',
        '--out',
        dest,
      ]).status,
      0,
    );
    assert.equal(
      JSON.parse(fs.readFileSync(path.join(dest, 'env.json'))).env.MEMBER_SESSION_BASE_URL,
      'http://member:8080',
    );
  } finally {
    fs.rmSync(temp, { recursive: true, force: true });
  }
});

test('기존 인증 묶음의 Live 토큰은 일반 모드에서 제거하고 명시적 방송 실행에서만 전달한다', () => {
  const temp = fs.mkdtempSync(path.join(os.tmpdir(), 'optional-live-auth-'));
  try {
    const dest = path.join(temp, 'keys');
    const liveEnv = { ...process.env, COMPOSE_PROFILES: 'live' };
    assert.equal(run(['create', '--access-ttl', 'PT15M', '--refresh-ttl', 'P1D', '--out', dest], liveEnv).status, 0);
    const envPath = path.join(dest, 'env.json');
    for (const service of ['apps', 'member', 'commercecore']) {
      const probe = `const a = require('node:assert/strict');
        const live = (process.env.COMPOSE_PROFILES || '').split(',').includes('live');
        if ('${service}' === 'apps') a.equal(process.env.BACKEND_LOCAL_LIVE_PROFILE, live ? 'live' : '');
        a.equal(Boolean(process.env.LIVE_MEMBER_SERVICE_TOKEN), live && '${service}' !== 'commercecore');
        a.equal(Boolean(process.env.LIVE_COMMERCECORE_SERVICE_TOKEN), live && '${service}' !== 'member');`;
      const args = ['exec', service, '--env', envPath, '--', process.execPath, '-e', probe];
      for (const profiles of ['', 'dev', 'live', 'dev,live']) {
        const result = run(args, { ...liveEnv, COMPOSE_PROFILES: profiles, LIVE_MEMBER_SERVICE_TOKEN: 'ambient', LIVE_COMMERCECORE_SERVICE_TOKEN: 'ambient' });
        assert.equal(result.status, 0, result.stderr);
      }
    }
  } finally {
    fs.rmSync(temp, { recursive: true, force: true });
  }
});
