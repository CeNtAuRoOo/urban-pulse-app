export interface Bucket {
  key: string | null;
  name: string | null;
  other: boolean;
  count: number;
}

export interface Statistics {
  calculatedAt: string;
  total: number;
  active: number;
  urgentActive: number;
  resolutionSample: number;
  meanResolutionHours: number | null;
  byStatus: Bucket[];
  byCategory: Bucket[];
  byDepartment: Bucket[];
  byPriority: Bucket[];
  createdDaily: { date: string; count: number }[];
}
