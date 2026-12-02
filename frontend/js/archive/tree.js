// Folder tree of an archive. Only selectable files can be checked; folders
// reflect the state of the selectable files below them.

export function isSelectable(entry) {
  // __MACOSX holds macOS metadata files which are named *.pdf but are no PDFs
  return !entry.isFolder && /\.pdf$/i.test(entry.path) && !entry.path.split('/').includes('__MACOSX');
}

export function buildTree(entries) {
  const root = { name: '', children: new Map(), files: [] };
  for (const entry of entries) {
    if (!entry.path) continue;
    const parts = entry.path.split('/');
    const fileName = entry.isFolder ? null : parts.pop();
    let folder = root;
    for (const part of parts) {
      if (!folder.children.has(part)) folder.children.set(part, { name: part, children: new Map(), files: [] });
      folder = folder.children.get(part);
    }
    if (fileName !== null) folder.files.push({ name: fileName, entry });
  }
  return root;
}

export function selectableEntries(folder) {
  return [
    ...[...folder.children.values()].flatMap(selectableEntries),
    ...folder.files.map((file) => file.entry).filter(isSelectable),
  ];
}
