import { Csrf } from './movie';

export interface ImportPage<T> { items: T[]; number: number; total: number; hasNext: boolean }
export interface ImportBatch {
  id: string; scope: string; format: string; parser: string; createdAt: string;
  state: string; stateLabel: string; lastError: string | null; total: number; waiting: number; rejected: number;
  added: number; linked: number; duplicates: number; ignored: number; pending: number;
}
export interface ImportItem {
  id: string; rowNumber: number; originalTitle: string; searchTitle: string; originalDateText: string;
  observedDate: string | null; state: string; stateLabel: string; reason: string | null;
}
export interface ImportIndex { batches: ImportPage<ImportBatch>; scopes: string[]; format: string; maxBytes: number; maxRecords: number; csrf: Csrf }
export interface ImportReport { batch: ImportBatch; records: ImportPage<ImportItem>; csrf: Csrf }
export interface ImportReceipt { id: string; eventId: string | null; suppressed: boolean; version: string; scope: string }
export interface ImportEvent {
  id: string; movieId: string; title: string; year: number | null; date: string | null;
  precision: string; completion: string; origin: string; version: string; sources: number; details: string;
}
export interface ImportMovie { id: string; title: string; year: number | null }
export interface ImportReview {
  batchId: string; item: ImportItem; version: string; receipt: ImportReceipt | null; event: ImportEvent | null;
  receipts: ImportPage<{ receipt: ImportReceipt; event: ImportEvent | null }>; events: ImportPage<ImportEvent>;
  movies: ImportPage<ImportMovie>; selectedMovie: ImportMovie | null; title: string;
  actions: { value: string; label: string; effect: string }[]; csrf: Csrf;
}
