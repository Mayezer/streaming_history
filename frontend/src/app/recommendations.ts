export interface Feature { id: string; label: string | null }
export interface Diversity {
  version: string; moved: number; withheld: number; maxPerDirector: number; types: number; withoutTypes: number;
}
export interface Recommendations {
  diversity: Diversity;
  rewatch: boolean;
  mode: 'PERSONALIZED' | 'GENERAL' | 'INSUFFICIENT' | 'EMPTY' | 'TRAINED';
  strategy: string;
  model: { state: string; message: string; version: string | null; activatedAt: string | null; intercept: number | null; inUse: boolean } | null;
  learning: { enabled: boolean; state: string; message: string; updatedAt: string | null };
  pool: {
    total: number; eligible: number; unresolved: number; stale: boolean; generatedAt: string;
    minimumYear: number;
    countryExclusions: { EXCLUDED_PRODUCTION_COUNTRY?: number; MISSING_COUNTRY?: number; INCOMPLETE_COUNTRY?: number };
    yearExclusions: { BEFORE_MIN_YEAR?: number; MISSING_YEAR?: number; CONFLICTING_METADATA?: number };
    refresh: { attemptedAt: string; succeededAt: string | null; failed: boolean } | null;
  };
  items: {
    id: string; localId: string | null; title: string | null; ratingLabel: string; score: number; rawPosition: number; interested: boolean;
    totals: { name: string; value: number }[];
    reasons: { block: string; feature: Feature; movieId: string; title: string | null; ratingLabel: string; rated: boolean; viewings: number; value: number }[];
    modelReasons: { block: string; feature: Feature; value: number }[];
    metadata: { sourceTitle: string | null; year: number | null; runtimeMinutes: number | null; description: string | null;
      genres: Feature[]; directors: Feature[]; revision: number; fetchedAt: string; expiresAt: string; stale: boolean };
    availability: { enabled: boolean; stale: boolean; warning: string | null; known: boolean; identityKnown: boolean;
      offers: { service: string; modality: string; addon: string | null }[]; fetchedAt: string | null; expiresAt: string | null; attemptedAt: string | null };
  }[];
  number: number;
  total: number;
  hasNext: boolean;
  interestCount: number;
  catalogEnabled: boolean;
  refreshRunning: boolean;
}
