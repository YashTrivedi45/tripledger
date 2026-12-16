import * as Crypto from 'expo-crypto';
import { File } from 'expo-file-system';
import { ImageManipulator, SaveFormat } from 'expo-image-manipulator';

import { toHex } from '@/api/receipts';

/** Longest side of an uploaded receipt photo, in pixels: readable, and well under the 10 MB limit. */
const MAX_SIDE = 2000;

/**
 * Re-encodes a photo as JPEG before upload. Re-encoding drops all metadata (EXIF: location, device, time), so none
 * of it leaves the phone.
 */
export async function prepareReceiptImage(
  uri: string,
  size: { width: number; height: number },
): Promise<{ bytes: Uint8Array; mime: string; sha256: string }> {
  const ctx = ImageManipulator.manipulate(uri);
  if (Math.max(size.width, size.height) > MAX_SIDE) {
    ctx.resize(size.width >= size.height ? { width: MAX_SIDE } : { height: MAX_SIDE });
  }
  const image = await ctx.renderAsync();
  const saved = await image.saveAsync({ format: SaveFormat.JPEG, compress: 0.8 });
  const buffer = await new File(saved.uri).arrayBuffer();
  const digest = await Crypto.digest(Crypto.CryptoDigestAlgorithm.SHA256, buffer);
  return { bytes: new Uint8Array(buffer), mime: 'image/jpeg', sha256: toHex(digest) };
}
