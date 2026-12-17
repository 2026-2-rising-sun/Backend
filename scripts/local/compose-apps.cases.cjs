const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');

const script = path.join(__dirname, 'compose-apps.cjs');
const composeFile = path.join(__dirname, 'docker-compose.yml');

test('전체 일반 전환·방송 실행·선택 재기동·종료의 Docker 경계를 검증한다', () => {
  const temp = fs.mkdtempSync(path.join(os.tmpdir(), 'compose-apps-test-'));
  const log = path.join(temp, 'calls.jsonl');
  try {
    // Docker 대역만 호출한다. 실제 컨테이너와 사용자의 프로젝트에는 접근하지 않는다.
    fs.writeFileSync(path.join(temp, 'docker'), `#!${process.execPath}
const fs = require('node:fs');
const args = process.argv.slice(2);
fs.appendFileSync(process.env.CALL_LOG, JSON.stringify({ args,
  project: process.env.BACKEND_DOCKER_PROJECT,
  port: process.env.COMMERCECORE_DOCKER_PORT,
  profiles: process.env.COMPOSE_PROFILES }) + '\\n');
process.exit(args.includes('stop') ? Number(process.env.STOP_STATUS || 0) : Number(process.env.APP_STATUS || 0));
`, { mode: 0o700 });
    const env = {
      ...process.env, PATH: `${temp}${path.delimiter}${process.env.PATH}`,
      CALL_LOG: log, COMPOSE_PROFILES: '', BACKEND_DOCKER_PROJECT: 'isolated-apps-fixture',
      COMMERCECORE_DOCKER_PORT: '18083',
    };
    const authFile = path.join(temp, 'auth.json');
    const authKeys = [
      'MEMBER_JWT_PUBLIC_KEY_SET_LOCATION', 'MEMBER_JWT_PRIVATE_KEY_LOCATION',
      'MEMBER_JWT_KEY_ID', 'MEMBER_ACCESS_TOKEN_TTL', 'MEMBER_REFRESH_TOKEN_TTL',
      'MEMBER_SESSION_BASE_URL', 'CATALOG_MEMBER_SERVICE_TOKEN',
      'COMMERCECORE_MEMBER_SERVICE_TOKEN', 'NOTIFICATION_MEMBER_SERVICE_TOKEN',
      'CATALOG_COMMERCECORE_SERVICE_TOKEN', 'COMMERCECORE_CATALOG_SERVICE_TOKEN',
      'COMMERCECORE_PAYMENT_SERVICE_TOKEN',
      'LIVE_MEMBER_SERVICE_TOKEN', 'LIVE_COMMERCECORE_SERVICE_TOKEN',
    ];
    fs.writeFileSync(authFile, JSON.stringify({
      purpose: 'isolated local development only',
      env: Object.fromEntries(authKeys.map(key => [key, 'synthetic-fixture-only'])),
    }));
    function run(args, overrides = {}, withAuth = false) {
      fs.writeFileSync(log, '');
      const command = withAuth
        ? [path.join(__dirname, 'auth-env.cjs'), 'exec', 'apps', '--env', authFile, '--', process.execPath, script, ...args]
        : [script, ...args];
      const result = spawnSync(process.execPath, command, {
        env: { ...env, ...overrides }, encoding: 'utf8', cwd: temp,
      });
      assert.equal(result.stderr, '');
      assert.equal(result.stdout, '');
      const calls = fs.readFileSync(log, 'utf8').trim().split('\n').filter(Boolean).map(JSON.parse);
      for (const call of calls) {
        assert.equal(call.project, 'isolated-apps-fixture');
        assert.equal(call.port, '18083');
        assert.equal(call.profiles, overrides.COMPOSE_PROFILES || '');
        assert.deepEqual(call.args.slice(0, 3), ['compose', '-f', composeFile]);
      }
      return { status: result.status, calls: calls.map(call => call.args.slice(3)) };
    }

    const start = ['up-all', '-d', '--no-build', '--force-recreate'];
    const expected = [['stop', 'live'], ['up', '-d', '--no-build', '--force-recreate']];
    assert.deepEqual(run(start), { status: 0, calls: expected });
    assert.deepEqual(run(start), { status: 0, calls: expected }); // 같은 명령을 재시도할 수 있다.
    assert.deepEqual(run(start, {}, true), { status: 0, calls: expected });
    assert.deepEqual(run(start, { STOP_STATUS: '17' }), { status: 17, calls: [['stop', 'live']] });
    assert.deepEqual(run(start, { COMPOSE_PROFILES: 'dev,live' }), { status: 0, calls: [expected[1]] });
    assert.deepEqual(run(start, { COMPOSE_PROFILES: 'live' }, true), { status: 0, calls: [expected[1]] });
    assert.deepEqual(run(['up', '-d', '--no-build', 'payment']), {
      status: 0, calls: [['up', '-d', '--no-build', 'payment']],
    });
    assert.deepEqual(run(['build', 'commercecore']), { status: 0, calls: [['build', 'commercecore']] });
    assert.deepEqual(run(['config', '--services'], { COMPOSE_PROFILES: undefined }), {
      status: 0, calls: [['config', '--services']],
    });
    assert.deepEqual(run(['up-all', '--help']), { status: 0, calls: [['up', '--help']] });
    const envFile = path.join(temp, 'fixture.env');
    fs.writeFileSync(envFile, '');
    const globalOptions = ['--project-name', 'separate-project', '--env-file', envFile];
    assert.deepEqual(run([...globalOptions, ...start]), {
      status: 0, calls: [
        [...globalOptions, 'stop', 'live'],
        [...globalOptions, ...expected[1]],
      ],
    });
    assert.deepEqual(run([...globalOptions, 'down']), {
      status: 0, calls: [[...globalOptions, '--profile', '*', 'down']],
    });
    for (const profiles of ['', 'live']) {
      assert.deepEqual(run(['down'], { COMPOSE_PROFILES: profiles }), {
        status: 0, calls: [['--profile', '*', 'down']],
      });
    }
    assert.deepEqual(run(['up', '-d', 'payment'], { APP_STATUS: '23' }), {
      status: 23, calls: [['up', '-d', 'payment']],
    });
    fs.writeFileSync(log, '');
    const help = spawnSync(process.execPath, [script, '--help'], { env, encoding: 'utf8' });
    assert.equal(help.status, 0);
    assert.match(help.stdout, /사용법:/);
    const invalid = spawnSync(process.execPath, [script, '--project-name'], { env, encoding: 'utf8' });
    assert.equal(invalid.status, 1);
    assert.match(invalid.stderr, /값이 필요합니다/);
    assert.equal(fs.readFileSync(log, 'utf8'), '');
  } finally {
    fs.rmSync(temp, { recursive: true, force: true });
  }
});
