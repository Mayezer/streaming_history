import { Csrf } from './movie';
export interface Metric { count: number; mae: number; meanMae: number }
export interface ControlModel {
  state: string; message: string; version: string | null; activatedAt: string | null; trainingCount: number;
  validation: Metric | null; test: Metric | null; inUse: boolean;
}
export interface ModelForm {
  model: ControlModel; learning: {enabled: boolean; state: string; message: string; version: string | null; updatedAt: string | null};
  generatedAt: string; csrf: Csrf;
}
export interface TrainingForm {
  coverage: {personalMovies: number; rated: number; zeroRatings: number; unratedViewed: number; ratedWithoutIdentity: number;
    ratedWithoutMetadata: number; ratedWithoutFeatures: number; missingGenres: number; missingDirectors: number;
    staleMetadata: number; eligibleLabels: number; poolMovies: number; eligibleCandidates: number; ratingDistribution: Record<string, number>};
  unresolvedImports: number; trainCount: number; validationCount: number; testCount: number; blockers: string[];
  protocol: string; limitations: string[]; generatedAt: string; csrf: Csrf;
}
export interface Comparison {
  activeStrategy: string; model: ControlModel | null;
  pool: {total: number; eligible: number; unresolved: number; refresh: {attemptedAt: string | null; succeededAt: string | null; failed: boolean} | null; stale: boolean; generatedAt: string};
  strategies: {label: string; version: string; mode: string; sharedWithContent: number; genres: number; directors: number;
    withoutGenres: number; withoutDirectors: number;
    items: {id: string; title: string | null; year: number | null; score: number; revision: string; fetchedAt: string; expiresAt: string; stale: boolean}[]}[];
}
export interface DataForm {
  preview: {token: string; exportedAt: string; expiresAt: string; collections: {name: string; count: number}[]} | null;
  csrf: Csrf;
}

export function downloadPrivate(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url; link.download = filename; link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
