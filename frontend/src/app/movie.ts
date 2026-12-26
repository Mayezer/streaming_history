export interface Movie { id: string; title: string | null; year: number | null }
export interface MovieEvent {
  id: string; observedDate: string | null; localTime: string | null; utcOffsetMinutes: number | null;
  zoneId: string | null; occurredAt: string | null; precisionLabel: string; platform: string | null;
  completionLabel: string; originLabel: string;
}
export interface MovieDetail {
  movie: Movie; total: number; lastDate: string | null; ratingLabel: string; ratingScore: string | null;
  items: MovieEvent[]; number: number; hasNext: boolean;
}
export interface Csrf { headerName: string; token: string }
export interface NewMovieForm { commandId: string; csrf: Csrf }
export interface ViewingFields {
  movieId: string; commandId: string; version: string; observedDate: string | null; localTime: string | null;
  utcOffsetMinutes: number | null; zoneId: string | null; timePrecision: string; platform: string | null;
  completion: string; confirmRepeat: boolean;
}
export interface ViewingEditor {
  movie: Movie; eventId: string | null; form: ViewingFields;
  precisions: { value: string; label: string }[]; completions: { value: string; label: string }[]; csrf: Csrf;
}
