export interface Overview {
  summary: {
    films: number;
    viewings: number;
    ratedFilms: number;
    averageLabel: string;
    undatedViewings: number;
  };
  recent: RecentMovie[];
  generatedAt: string;
}

export interface RecentMovie {
  id: string;
  title: string | null;
  year: number | null;
  viewings: number;
  lastDate: string | null;
  ratingLabel: string;
}
