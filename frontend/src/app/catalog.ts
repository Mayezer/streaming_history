import { Csrf } from './movie';
export interface CatalogMovie { id: string; title: string | null; year: number | null }
export interface CatalogMetadata {
  id: string; title: string | null; sourceTitle: string | null; year: number | null; runtimeMinutes: number | null;
  description: string | null; genres: {id: string; label: string | null}[]; directors: {id: string; label: string | null}[];
  revision: string; fetchedAt: string; expiresAt: string; stale: boolean;
}
export interface CatalogSearch {
  title: string; year: number | null; number: number; hasNext: boolean; consulted: boolean; items: CatalogMetadata[];
  warning: string | null; enabled: boolean; target: CatalogMovie | null; csrf: Csrf;
}
export interface CatalogDetail {
  id: string | null; metadata: CatalogMetadata | null; localId: string | null; target: CatalogMovie | null;
  enabled: boolean; warning: string | null; csrf: Csrf;
}
export interface CatalogAvailability {
  id: string; enabled: boolean; stale: boolean; warning: string | null; known: boolean; identityKnown: boolean;
  offers: {service: string; modality: string; addon: string | null; link: string | null; expiresAt: string | null}[];
  fetchedAt: string | null; expiresAt: string | null; attemptedAt: string | null; csrf: Csrf;
}

export interface CatalogPool {
  total: number; enabled: boolean; running: boolean; attemptedAt: string | null; succeededAt: string | null;
  failed: boolean; stale: boolean; generatedAt: string; csrf: Csrf;
  runs: CatalogRun[]; coverage: CatalogCoverage | null; genres: {id: string; label: string}[];
}
export interface CatalogRun {
  id: string; scope: string; queryVersion: string; policyVersion: string; state: 'PARTIAL' | 'COMPLETE' | 'LIMITED' | 'FAILED';
  nextOffset: number; pages: number; received: number; uniqueReceived: number; verified: number; added: number;
  pendingIdentity: number; pendingCountry: number; pendingYear: number; blockedCountry: number; blockedYear: number;
  ready: number; startedAt: string; updatedAt: string; retryAt: string | null;
}
export interface CatalogCoverage {
  metadata: number; outsidePool: number; eligible: number; pendingCountry: number; pendingYear: number;
  blockedCountry: number; blockedYear: number; withGenres: number; withTypes: number; withArtwork: number;
  withSynopsis: number; withTrailer: number;
}
