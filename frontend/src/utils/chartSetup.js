import {
  Chart as ChartJS,
  CategoryScale,
  LinearScale,
  PointElement,
  LineElement,
  BarElement,
  ArcElement,
  Filler,
  Tooltip,
  Legend,
} from 'chart.js'

ChartJS.register(
  CategoryScale,
  LinearScale,
  PointElement,
  LineElement,
  BarElement,
  ArcElement,
  Filler,
  Tooltip,
  Legend
)

export const CHART_THEME = {
  text: '#9AA9C4',
  grid: 'rgba(34, 48, 77, 0.55)',
  accent: '#4F8CFF',
  positive: '#22C55E',
  negative: '#F43F5E',
  warning: '#F59E0B',
  surface: '#111A2E',
}
