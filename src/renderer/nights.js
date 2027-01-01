// The last nights, drawn the same on the lock screen and in the report (Report.kt on Android).
const scoreClass = (night) => {
  if (!night.tracked) return 'untracked';
  if (night.perfect) return 'perfect';
  return night.score >= 90 ? 'good' : 'weak';
};

const nightColumn = (night) => {
  const date = new Date(night.date);
  const column = document.createElement('div');
  column.className = `night ${scoreClass(night)}`;
  column.title = night.tracked
    ? `${date.toLocaleDateString([], { weekday: 'long', month: 'short', day: 'numeric' })}: ` +
      (night.unlocks ? `${plural(night.unlocks, 'unlock')}, ${duration(night.unlockedMinutes)}` : 'no unlocks')
    : 'Not tracked yet';
  const bar = document.createElement('div');
  bar.className = 'bar';
  const fill = document.createElement('div');
  fill.className = 'fill';
  fill.style.height = `${night.tracked ? Math.max(night.score, 4) : 0}%`;
  bar.append(fill);
  const pct = Object.assign(document.createElement('span'), {
    className: 'pct',
    textContent: night.tracked ? (night.perfect ? '✓' : `${night.score}%`) : '–',
  });
  const day = Object.assign(document.createElement('span'), {
    className: 'day',
    textContent: date.toLocaleDateString([], { weekday: 'short' }),
  });
  column.append(pct, bar, day);
  return column;
};

const nightStats = (week) =>
  week.trackedNights
    ? [`${week.averageScore}% focused`, `${week.perfectNights} of ${week.trackedNights} perfect`, week.streak ? `${week.streak}-night streak` : null]
        .filter(Boolean)
        .join(' · ')
    : '';
