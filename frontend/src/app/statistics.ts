export interface Statistics {
  summary: {
    films: number;
    viewings: number;
    ratedFilms: number;
    averageLabel: string;
    undatedViewings: number;
  };
  periods: { year: number; films: number; viewings: number }[];
  genres: { id: string | null; label: string | null; films: number; viewings: number }[];
  generatedAt: string;
}
