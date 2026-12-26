import { Csrf } from './movie';

export interface RatingEditor {
  movieId: string | null; externalId: string | null; title: string | null; year: number | null; viewings: number;
  version: string; ratingScore: string | null; ratingLabel: string; reaction: string | null;
  choices: { name: string; label: string; icon: string; score: string }[]; csrf: Csrf;
}
export interface PreferenceEditor {
  externalId: string; title: string | null; year: number | null; version: string; strategy: string;
  rewatch: boolean; interestId: string | null; interestedAt: string | null; csrf: Csrf;
}
export interface FeedbackPage {
  items: { movieId: string; title: string | null; year: number | null; version: string; updatedAt: string }[];
  number: number; total: number; hasNext: boolean; csrf: Csrf;
}
