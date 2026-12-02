import { openArchive, PasswordError } from './reader.js';
import { buildTree, isSelectable, selectableEntries } from './tree.js';
import { uploadNames } from './names.js';

function element(tag, props = {}, ...children) {
  const node = Object.assign(document.createElement(tag), props);
  node.append(...children.filter(Boolean));
  return node;
}

function formatSize(bytes) {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

/**
 * Shows the content of an archive and extracts the selected PDFs.
 * @returns {Promise<File[]>} empty if the user cancelled
 */
export function pickFromArchive(file) {
  return new Promise((resolve) => {
    const title = element('h3', { textContent: file.name });
    const body = element('div', { className: 'archive-body' });
    const error = element('div', { className: 'error-message' });
    const password = element('input', { type: 'password', placeholder: 'Password', autocomplete: 'off' });
    const passwordRow = element('div', { className: 'archive-password hidden' },
      element('label', { textContent: 'This archive is password protected' }), password);
    const cancel = element('button', { type: 'button', className: 'btn btn-secondary', textContent: 'Cancel' });
    const confirm = element('button', { type: 'submit', className: 'btn btn-primary', textContent: 'Upload', disabled: true });
    const form = element('form', {}, title, body, passwordRow, error,
      element('div', { className: 'archive-actions' }, cancel, confirm));
    const dialog = element('dialog', { className: 'archive-dialog' }, form);

    let archive = null;
    let closed = false;
    const selected = new Set();
    let onSubmit = () => {};

    const close = (files) => {
      if (closed) return;
      closed = true;
      archive?.close();
      dialog.close();
      dialog.remove();
      resolve(files);
    };

    cancel.addEventListener('click', () => close([]));
    dialog.addEventListener('cancel', (e) => { e.preventDefault(); close([]); });
    form.addEventListener('submit', (e) => { e.preventDefault(); onSubmit(); });

    const askPassword = (message) => {
      passwordRow.classList.remove('hidden');
      error.textContent = message;
      password.select();
      password.focus();
    };

    async function load() {
      confirm.disabled = true;
      error.textContent = '';
      body.textContent = 'Reading archive…';
      try {
        archive = await openArchive(file, password.value);
      } catch (err) {
        if (closed) return;
        body.textContent = '';
        if (err instanceof PasswordError) {
          // File names are encrypted: the password is needed to list them
          askPassword(password.value ? 'Wrong password' : '');
          confirm.textContent = 'Open';
          confirm.disabled = false;
          onSubmit = load;
        } else {
          error.textContent = `Could not read the archive: ${err.message}`;
        }
        return;
      }
      if (closed) return archive.close();
      showContent();
    }

    function showContent() {
      const tree = buildTree(archive.entries);
      const all = selectableEntries(tree);
      const names = uploadNames(all.map((entry) => entry.path));
      const nameOf = new Map(all.map((entry, i) => [entry, names[i]]));
      all.forEach((entry) => selected.add(entry));

      const checkboxes = []; // [checkbox, entries it controls]
      const counter = element('span', { className: 'archive-counter' });

      const refresh = () => {
        for (const [checkbox, entries] of checkboxes) {
          const count = entries.filter((entry) => selected.has(entry)).length;
          checkbox.checked = entries.length > 0 && count === entries.length;
          checkbox.indeterminate = count > 0 && count < entries.length;
        }
        counter.textContent = `${selected.size} of ${all.length} PDFs selected`;
        confirm.disabled = selected.size === 0;
        passwordRow.classList.toggle('hidden', ![...selected].some((entry) => entry.encrypted));
      };

      const checkbox = (entries) => {
        const box = element('input', { type: 'checkbox', disabled: entries.length === 0 });
        box.addEventListener('change', () => {
          entries.forEach((entry) => (box.checked ? selected.add(entry) : selected.delete(entry)));
          refresh();
        });
        checkboxes.push([box, entries]);
        return box;
      };

      const renderFolder = (folder) => {
        const list = element('ul');
        for (const child of folder.children.values()) {
          const entries = selectableEntries(child);
          const toggle = element('button', { type: 'button', className: 'archive-toggle', textContent: '▾', title: 'Expand / collapse' });
          const content = renderFolder(child);
          toggle.addEventListener('click', () => {
            toggle.textContent = content.classList.toggle('hidden') ? '▸' : '▾';
          });
          list.append(element('li', {},
            element('div', { className: `archive-row${entries.length ? '' : ' disabled'}` },
              toggle, element('label', {}, checkbox(entries), element('span', { textContent: `📁 ${child.name}` }))),
            content));
        }
        for (const { name, entry } of folder.files) {
          const usable = isSelectable(entry);
          const uploadName = nameOf.get(entry);
          list.append(element('li', {},
            element('div', { className: `archive-row${usable ? '' : ' disabled'}` },
              element('span', { className: 'archive-toggle' }),
              element('label', {},
                checkbox(usable ? [entry] : []),
                element('span', { className: 'archive-name' },
                  `${entry.encrypted ? '🔒 ' : ''}${name}`,
                  usable && uploadName !== name && element('small', { textContent: `uploads as ${uploadName}` })),
                element('span', { className: 'file-size', textContent: formatSize(entry.size) })))));
        }
        return list;
      };

      body.textContent = '';
      body.append(
        element('div', { className: 'archive-summary' },
          element('label', {}, checkbox(all), element('span', { textContent: 'Select all' })), counter),
        element('div', { className: 'archive-tree' }, renderFolder(tree)));
      error.textContent = '';
      confirm.textContent = 'Upload';
      refresh();

      onSubmit = async () => {
        const entries = all.filter((entry) => selected.has(entry));
        if (!entries.length || confirm.disabled) return;
        confirm.disabled = true;
        confirm.textContent = 'Extracting…';
        error.textContent = '';
        try {
          const blobs = await archive.extract(entries, password.value);
          close(blobs.map((blob, i) => new File([blob], nameOf.get(entries[i]), { type: 'application/pdf' })));
        } catch (err) {
          if (closed) return;
          confirm.disabled = false;
          confirm.textContent = 'Upload';
          if (err instanceof PasswordError) askPassword(password.value ? 'Wrong password' : 'Please enter the password');
          else error.textContent = `Could not extract: ${err.message}`;
        }
      };
    }

    document.body.append(dialog);
    dialog.showModal();
    load();
  });
}
