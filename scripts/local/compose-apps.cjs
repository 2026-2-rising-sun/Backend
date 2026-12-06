const path = require('node:path');
const { spawnSync } = require('node:child_process');

const input = process.argv.slice(2);
const compose = ['compose', '-f', path.join(__dirname, 'docker-compose.yml')];
const liveEnabled = (process.env.COMPOSE_PROFILES || '').split(',').includes('live');

function run(args) {
  const result = spawnSync('docker', [...compose, ...args], {
    env: { ...process.env, COMPOSE_PROFILES: process.env.COMPOSE_PROFILES || '' },
    stdio: 'inherit', shell: false,
  });
  if (result.error) throw result.error;
  return result.status ?? 1;
}

function main() {
  while (['--project-name', '-p', '--env-file'].includes(input[0])) {
    const option = input.shift();
    const value = input.shift();
    if (!value || value.startsWith('-')) throw new Error(`${option} 값이 필요합니다.`);
    compose.push(option, value);
  }
  const [command, ...args] = input;
  if (command === '--help' || command === '-h') {
    console.log('사용법: node scripts/local/compose-apps.cjs [--project-name 이름] [--env-file 경로] <up-all|up|down|build|logs|ps|stop|rm|config> [옵션·서비스]');
    return 0;
  }
  if (!command || command.startsWith('-')) {
    throw new Error('사용법: node scripts/local/compose-apps.cjs <up-all|up|down|build|logs|ps|stop|rm|config> [옵션·서비스]');
  }
  // 일반 모드로 바꿀 때 기존 Live가 인증 없는 Member·Core에 계속 접근하지 않게 먼저 멈춘다.
  const help = args.includes('--help') || args.includes('-h');
  const stopped = command === 'up-all' && !liveEnabled && !help ? run(['stop', 'live']) : 0;
  if (stopped !== 0) return stopped;
  const operation = command === 'up-all' ? 'up' : command;
  return run(operation === 'down' ? ['--profile', '*', operation, ...args] : [operation, ...args]);
}

try {
  process.exitCode = main();
} catch (error) {
  console.error(error.message);
  process.exitCode = 1;
}
