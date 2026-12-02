// 7-Zip runs synchronously, so it gets its own worker. One worker per command.
import SevenZip from '../../vendor/7z/7zz.es6.js';
import { normalizePath } from './reader.js';

const ARCHIVE = '/in/archive.7z';

async function run(file, args, listFile) {
  const output = [];
  const sevenZip = await SevenZip({
    print: (line) => output.push(line),
    printErr: (line) => output.push(line),
  });
  // Reads the File on demand instead of copying it into memory
  sevenZip.FS.mkdir('/in');
  sevenZip.FS.mount(sevenZip.WORKERFS, { blobs: [{ name: 'archive.7z', data: file }] }, '/in');
  if (listFile) sevenZip.FS.writeFile('/list', listFile);

  let code;
  try {
    code = sevenZip.callMain(args);
  } catch (err) {
    code = err.status ?? 2;
  }
  return { code, output: output.join('\n'), FS: sevenZip.FS };
}

function parseListing(output) {
  return output.split(/\n\s*\n/).flatMap((block) => {
    const fields = {};
    for (const line of block.split('\n')) {
      // The first line can be prefixed by progress output
      const match = line.match(/(Path|Size|Attributes|Folder|Encrypted) = (.*)$/);
      if (match) fields[match[1]] = match[2];
    }
    if (!fields.Path) return [];
    return [{
      rawPath: fields.Path,
      path: normalizePath(fields.Path),
      size: Number(fields.Size) || 0,
      isFolder: fields.Folder === '+' || /^D/.test(fields.Attributes || ''),
      encrypted: fields.Encrypted === '+',
    }];
  });
}

self.onmessage = async ({ data: { command, file, password, paths } }) => {
  try {
    // -p is always passed, otherwise 7-Zip would wait for input
    const passwordArg = `-p${password || ''}`;

    if (command === 'list') {
      const result = await run(file, ['l', '-slt', '-ba', '-bsp0', '-sccUTF-8', passwordArg, ARCHIVE]);
      if (result.code !== 0) {
        if (/password|encrypted/i.test(result.output)) return self.postMessage({ passwordError: true });
        return self.postMessage({ error: 'Could not read the archive. Is it damaged?' });
      }
      return self.postMessage({ entries: parseListing(result.output) });
    }

    const result = await run(
      file,
      ['x', '-o/out', '-y', '-bsp0', '-spd', '-scsUTF-8', passwordArg, ARCHIVE, '@/list'],
      `${paths.join('\n')}\n`,
    );
    if (result.code !== 0) {
      if (/password|encrypted/i.test(result.output)) return self.postMessage({ passwordError: true });
      return self.postMessage({ error: 'Could not extract the archive. Is it damaged?' });
    }
    const blobs = paths.map((path) => new Blob([result.FS.readFile(`/out/${path}`)], { type: 'application/pdf' }));
    return self.postMessage({ blobs });
  } catch (err) {
    return self.postMessage({ error: err.message || 'Could not process the archive' });
  }
};
