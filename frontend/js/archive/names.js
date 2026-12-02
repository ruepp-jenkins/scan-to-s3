// Upload names for the PDFs of one archive. The bucket is flat, so equal names
// would overwrite each other.

const MAX_LENGTH = 255;

// Must match sanitizeFilename() in backend/src/services/s3.js
export function bucketKey(name) {
  return name.replace(/[^a-zA-Z0-9._-]/g, '_').replace(/_{2,}/g, '_').substring(0, MAX_LENGTH);
}

function withSuffix(name, suffix) {
  const extension = name.slice(-4);
  return name.slice(0, -4).slice(0, MAX_LENGTH - extension.length - suffix.length) + suffix + extension;
}

/**
 * @param {string[]} paths all PDF paths of the archive ('/' separated)
 * @returns {string[]} upload name per path, same order
 */
export function uploadNames(paths) {
  const baseName = (path) => path.slice(path.lastIndexOf('/') + 1);
  const count = new Map();
  for (const path of paths) {
    const key = bucketKey(baseName(path));
    count.set(key, (count.get(key) || 0) + 1);
  }
  const isDuplicate = (path) => count.get(bucketKey(baseName(path))) > 1;

  const used = new Set();
  const names = new Array(paths.length);
  const assign = (index, wanted) => {
    let name = withSuffix(wanted, '');
    for (let n = 2; used.has(bucketKey(name)); n++) name = withSuffix(wanted, `-${n}`);
    used.add(bucketKey(name));
    names[index] = name;
  };

  // Unique names first, so that they stay unchanged
  paths.forEach((path, i) => { if (!isDuplicate(path)) assign(i, baseName(path)); });
  paths.forEach((path, i) => { if (isDuplicate(path)) assign(i, path.split('/').join('_')); });
  return names;
}
