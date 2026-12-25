export interface ReactionOption {
  label: string;
  minimumScore: string;
  score: string;
}

export interface HistoryPage {
  items: {
    id: string;
    title: string | null;
    year: number | null;
    viewings: number;
    lastDate: string | null;
    ratingLabel: string;
  }[];
  number: number;
  total: number;
  hasNext: boolean;
  reactions: ReactionOption[];
}
