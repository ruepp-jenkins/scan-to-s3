// Common interface for ZIP and 7z. Everything happens in the browser.
//
// openArchive(file, password) -> {
//   entries: [{ path, size, isFolder, encrypted }],
//   extract(entries, password) -> Promise<Blob[]>,
//   close()
// }
// Both throw PasswordError if a password is missing or wrong.

export class PasswordError extends Error {}

export const isArchive = (name) => /\.(zip|7z)$/i.test(name);

export const normalizePath = (path) =>
  path.replace(/\\/g, '/').split('/').filter((part) => part && part !== '.' && part !== '..').join('/');

export async function openArchive(file, password) {
  return /\.7z$/i.test(file.name) ? openSevenZip(file, password) : openZip(file);
}

async function openZip(file) {
  const zip = await import('../../vendor/zip.js');
  zip.configure({ useWebWorkers: false });
  const reader = new zip.ZipReader(new zip.BlobReader(file));
  const entries = (await reader.getEntries()).map((entry) => ({
    path: normalizePath(entry.filename),
    size: entry.uncompressedSize,
    isFolder: entry.directory,
    encrypted: entry.encrypted,
    source: entry,
  }));

  return {
    entries,
    async extract(selected, password) {
      const blobs = [];
      for (const entry of selected) {
        if (entry.encrypted && !password) throw new PasswordError();
        try {
          blobs.push(await entry.source.getData(new zip.BlobWriter('application/pdf'), {
            password: entry.encrypted ? password : undefined,
            checkSignature: true,
          }));
        } catch (err) {
          // A wrong ZipCrypto password can also show up as corrupt data
          if (entry.encrypted) throw new PasswordError();
          throw err;
        }
      }
      return blobs;
    },
    close: () => reader.close(),
  };
}

function runSevenZip(message) {
  return new Promise((resolve, reject) => {
    const worker = new Worker(new URL('./sevenz.worker.js', import.meta.url), { type: 'module' });
    worker.onmessage = ({ data }) => {
      worker.terminate();
      if (data.passwordError) reject(new PasswordError());
      else if (data.error) reject(new Error(data.error));
      else resolve(data);
    };
    worker.onerror = () => {
      worker.terminate();
      reject(new Error('Could not load the 7z library'));
    };
    worker.postMessage(message);
  });
}

async function openSevenZip(file, password) {
  const { entries } = await runSevenZip({ command: 'list', file, password });
  return {
    entries,
    async extract(selected, extractPassword) {
      const { blobs } = await runSevenZip({
        command: 'extract',
        file,
        password: extractPassword || password,
        paths: selected.map((entry) => entry.rawPath),
      });
      return blobs;
    },
    close() {},
  };
}
