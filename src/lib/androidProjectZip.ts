import fs from 'fs';
import path from 'path';

export interface AndroidProjectFile {
  relativePath: string;
  sizeBytes: number;
  content: string;
}

const CRC_TABLE = (() => {
  const table = new Uint32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) {
      c = (c & 1) !== 0 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    }
    table[n] = c >>> 0;
  }
  return table;
})();

export function crc32(buffer: Buffer): number {
  let crc = 0xffffffff;
  for (let i = 0; i < buffer.length; i++) {
    crc = CRC_TABLE[(crc ^ buffer[i]) & 0xff] ^ (crc >>> 8);
  }
  return (crc ^ 0xffffffff) >>> 0;
}

const EXCLUDED_SECRET_FILENAMES = new Set([
  'local.properties',
  'google-services.json',
  'keystore.properties',
  '.env',
  '.env.local',
]);

const EXCLUDED_SECRET_EXTENSIONS = new Set([
  '.jks',
  '.keystore',
  '.p12',
  '.pfx',
  '.pem',
  '.key',
]);

function isSensitiveOrExcludedEntry(name: string): boolean {
  const lower = name.toLowerCase();
  if ((name.startsWith('.') && name !== '.github') || name === 'build') return true;
  if (EXCLUDED_SECRET_FILENAMES.has(lower)) return true;
  if (lower.startsWith('.env') || lower.endsWith('.env')) return true;
  if (lower.startsWith('service-account') && lower.endsWith('.json')) return true;
  const ext = path.extname(lower);
  return EXCLUDED_SECRET_EXTENSIONS.has(ext);
}

export function collectAndroidProjectFiles(androidRootDir: string): AndroidProjectFile[] {
  if (!fs.existsSync(androidRootDir)) return [];
  const rootReal = fs.realpathSync(androidRootDir);
  const rootPrefix = rootReal.endsWith(path.sep) ? rootReal : `${rootReal}${path.sep}`;
  const results: AndroidProjectFile[] = [];

  const walk = (currentDir: string) => {
    const entries = fs.readdirSync(currentDir, { withFileTypes: true });
    for (const entry of entries) {
      if (entry.isSymbolicLink() || isSensitiveOrExcludedEntry(entry.name)) continue;
      const fullPath = path.resolve(currentDir, entry.name);
      if (!fullPath.startsWith(rootPrefix)) continue;

      if (entry.isDirectory()) {
        walk(fullPath);
      } else if (entry.isFile()) {
        const realFile = fs.realpathSync(fullPath);
        if (!realFile.startsWith(rootPrefix)) continue;
        const rel = path.relative(rootReal, realFile).split(path.sep).join('/');
        const content = fs.readFileSync(realFile, 'utf8');
        results.push({
          relativePath: rel,
          sizeBytes: Buffer.byteLength(content, 'utf8'),
          content,
        });
      }
    }
  };

  walk(rootReal);
  return results.sort((a, b) => a.relativePath.localeCompare(b.relativePath));
}

/**
 * Builds a valid PKZIP archive (method 0 / stored) with zero external dependencies.
 */
export function buildZipBuffer(files: AndroidProjectFile[], rootPrefix = 'noca-pocket-android'): Buffer {
  const localParts: Buffer[] = [];
  const centralParts: Buffer[] = [];
  let offset = 0;

  for (const file of files) {
    const entryName = rootPrefix ? `${rootPrefix}/${file.relativePath}` : file.relativePath;
    const nameBuf = Buffer.from(entryName, 'utf8');
    const dataBuf = Buffer.from(file.content, 'utf8');
    const crc = crc32(dataBuf);

    // Local File Header (30 bytes + filename)
    const localHeader = Buffer.alloc(30);
    localHeader.writeUInt32LE(0x04034b50, 0); // Local file header signature
    localHeader.writeUInt16LE(20, 4); // Version needed to extract
    localHeader.writeUInt16LE(0x0800, 6); // UTF-8 flag
    localHeader.writeUInt16LE(0, 8); // Compression method: store
    localHeader.writeUInt16LE(0, 10); // Mod time
    localHeader.writeUInt16LE(0, 12); // Mod date
    localHeader.writeUInt32LE(crc, 14);
    localHeader.writeUInt32LE(dataBuf.length, 18);
    localHeader.writeUInt32LE(dataBuf.length, 22);
    localHeader.writeUInt16LE(nameBuf.length, 26);
    localHeader.writeUInt16LE(0, 28); // Extra field length

    localParts.push(localHeader, nameBuf, dataBuf);

    // Central Directory Header (46 bytes + filename)
    const centralHeader = Buffer.alloc(46);
    centralHeader.writeUInt32LE(0x02014b50, 0); // Central directory signature
    centralHeader.writeUInt16LE(20, 4); // Version made by
    centralHeader.writeUInt16LE(20, 6); // Version needed
    centralHeader.writeUInt16LE(0x0800, 8); // UTF-8 flag
    centralHeader.writeUInt16LE(0, 10); // Method: store
    centralHeader.writeUInt16LE(0, 12); // Mod time
    centralHeader.writeUInt16LE(0, 14); // Mod date
    centralHeader.writeUInt32LE(crc, 16);
    centralHeader.writeUInt32LE(dataBuf.length, 20);
    centralHeader.writeUInt32LE(dataBuf.length, 24);
    centralHeader.writeUInt16LE(nameBuf.length, 28);
    centralHeader.writeUInt16LE(0, 30); // Extra length
    centralHeader.writeUInt16LE(0, 32); // Comment length
    centralHeader.writeUInt16LE(0, 34); // Disk number
    centralHeader.writeUInt16LE(0, 36); // Internal attrs
    centralHeader.writeUInt32LE(0, 38); // External attrs
    centralHeader.writeUInt32LE(offset, 42); // Relative offset of local header

    centralParts.push(centralHeader, nameBuf);
    offset += localHeader.length + nameBuf.length + dataBuf.length;
  }

  const centralDirectory = Buffer.concat(centralParts);
  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(0x06054b50, 0); // EOCD signature
  eocd.writeUInt16LE(0, 4); // Disk number
  eocd.writeUInt16LE(0, 6); // Central dir disk
  eocd.writeUInt16LE(files.length, 8); // Entries on disk
  eocd.writeUInt16LE(files.length, 10); // Total entries
  eocd.writeUInt32LE(centralDirectory.length, 12); // Size of central dir
  eocd.writeUInt32LE(offset, 16); // Offset of central dir
  eocd.writeUInt16LE(0, 20); // Comment length

  return Buffer.concat([...localParts, centralDirectory, eocd]);
}
