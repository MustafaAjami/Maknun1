import { cp, mkdir } from 'node:fs/promises';

const out = new URL('../www/', import.meta.url);
await mkdir(out, { recursive: true });
await cp(
  new URL('../../app/src/main/assets/index.html', import.meta.url),
  new URL('index.html', out)
);
console.log('Copied MAKNUN index.html to desktop/www/');
