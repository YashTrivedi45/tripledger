import { Directory, File, Paths } from 'expo-file-system';
import * as Sharing from 'expo-sharing';

import type { FileDeps } from './exportFile';

/** The phone's file system and share sheet. */
export const deviceFiles: FileDeps = {
  async download(url, fileName) {
    const dir = new Directory(Paths.cache, 'exports');
    if (!dir.exists) dir.create({ intermediates: true, idempotent: true });
    const file = await File.downloadFileAsync(url, new File(dir, fileName), { idempotent: true });
    return file.uri;
  },
  canShare: () => Sharing.isAvailableAsync(),
  share: (uri, mime, title) =>
    Sharing.shareAsync(uri, {
      mimeType: mime,
      dialogTitle: title,
      UTI: 'org.openxmlformats.spreadsheetml.sheet',
    }),
};
