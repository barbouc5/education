import { VersionedExecutionReport } from '../../core/models/versioned-robot-execution.models';

/** Fail-closed check before making any persisted report available as a download. */
export async function verifyReportBlob(blob: Blob, metadata: Pick<VersionedExecutionReport, 'byteSize' | 'sha256'>): Promise<void> {
  if (blob.size !== metadata.byteSize) throw new Error('REPORT_SIZE_MISMATCH');
  if (!globalThis.crypto?.subtle) throw new Error('REPORT_DIGEST_UNAVAILABLE');
  const bytes = await blob.arrayBuffer();
  const digest = Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256', bytes)))
    .map(value => value.toString(16).padStart(2, '0')).join('');
  if (digest !== metadata.sha256) throw new Error('REPORT_DIGEST_MISMATCH');
}
