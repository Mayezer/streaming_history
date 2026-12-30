import { Csrf } from './movie';
import type { Recommendations } from './recommendations';
export interface Metric { count: number; mae: number; meanMae: number }
export interface ControlModel {
  state: string; message: string; version: string | null; activatedAt: string | null; trainingCount: number;
  validation: Metric | null; test: Metric | null; inUse: boolean;
}
export interface ModelForm {
  preferences: {profile: {version: string; genres: string[]}; revision: number; options: {id: string; label: string | null}[]};
  model: ControlModel; learning: {enabled: boolean; state: string; message: string; version: string | null; updatedAt: string | null};
  generatedAt: string; csrf: Csrf;
}
export interface TrainingForm {
  retainedFilms: number; excludedCountries: number; pendingCountries: number;
  coverage: {personalMovies: number; rated: number; zeroRatings: number; unratedViewed: number; ratedWithoutIdentity: number;
    ratedWithoutMetadata: number; ratedWithoutFeatures: number; missingGenres: number; missingTypes: number; missingDirectors: number;
    staleMetadata: number; eligibleLabels: number; poolMovies: number; eligibleCandidates: number; ratingDistribution: Record<string, number>};
  unresolvedImports: number; trainCount: number; validationCount: number; testCount: number; blockers: string[];
  protocol: string; limitations: string[]; generatedAt: string; csrf: Csrf;
}
export interface Comparison {
  activeStrategy: string; model: ControlModel | null;
  pool: Recommendations['pool'];
  strategies: {label: string; version: string; mode: string; sharedWithContent: number; genres: number; directors: number;
    diversity: Recommendations['diversity']; withoutGenres: number; withoutDirectors: number;
    items: {id: string; title: string | null; year: number | null; score: number; rawPosition: number; revision: string; fetchedAt: string; expiresAt: string; stale: boolean}[]}[];
}
interface ExportScope { partial: true; retained: number; excluded: number; pending: number }
export interface DataForm {
  scope: ExportScope | null;
  preview: {scope: ExportScope | null; preferences?: {version: string; genres: string[]} | null; token: string; exportedAt: string; expiresAt: string; collections: {name: string; count: number}[]} | null;
  csrf: Csrf;
}

export function downloadPrivate(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url; link.download = filename; link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
