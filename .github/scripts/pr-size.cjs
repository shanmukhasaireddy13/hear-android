// Gives a pull request one size label from the lines it adds and removes.
// Run by .github/workflows/pr-labels.yml through actions/github-script.

const SIZES = [
  ['size: XS', 10],
  ['size: S', 50],
  ['size: M', 200],
  ['size: L', 500],
  ['size: XL', 1000],
  ['size: XXL', Infinity],
];

const TRANSLATIONS = 'area: translations';

// Vendored and generated files aren't written here, so they say nothing about the work to review.
const VENDORED = [
  /^solver\/src\/main\/cpp\/quickjs\//,
  /^solver\/src\/main\/assets\/[^/]*\.min\.js$/,
  /^gradlew(\.bat)?$/,
  /^gradle\/wrapper\//,
];

// A language or region qualifier. values-night, values-v31 and values-car are not translations.
function isTranslation(path) {
  return /^[^/]+\/src\/main\/res\/values-(?!car(?:-|\/))(?:[a-z]{2,3}(?:-r(?:[A-Z]{2}|[0-9]{3}))?|b\+[^/]+)\//.test(path);
}

// Adding a language can also touch the README and a module's build file.
function goesWithTranslations(path) {
  return path === 'README.md' || /^[^/]+\/build\.gradle\.kts$/.test(path);
}

module.exports = async ({ github, context }) => {
  const repo = context.repo;
  const number = context.payload.pull_request.number;

  const files = await github.paginate(github.rest.pulls.listFiles, { ...repo, pull_number: number, per_page: 100 });
  const translates = files.some(({ filename }) => isTranslation(filename));
  // Translated lines only set the size when translating is all the pull request does.
  const translationsOnly = translates && files.every(({ filename }) =>
    isTranslation(filename) || goesWithTranslations(filename)
  );
  const lines = files
    .filter(({ filename }) => !VENDORED.some(pattern => pattern.test(filename)))
    .filter(({ filename }) => translationsOnly || !isTranslation(filename))
    .reduce((sum, { additions, deletions }) => sum + additions + deletions, 0);
  const [wanted] = SIZES.find(([, maximum]) => lines <= maximum);

  const issue = { ...repo, issue_number: number };
  const { data: labels } = await github.rest.issues.listLabelsOnIssue({ ...issue, per_page: 100 });
  const current = new Set(labels.map(({ name }) => name));
  // The labeler never takes a label away, so drop this one once no translated file is left.
  if (!translates && current.has(TRANSLATIONS)) {
    await github.rest.issues.removeLabel({ ...issue, name: TRANSLATIONS });
  }
  for (const [name] of SIZES) {
    if (name !== wanted && current.has(name)) {
      await github.rest.issues.removeLabel({ ...issue, name });
    }
  }
  if (!current.has(wanted)) {
    await github.rest.issues.addLabels({ ...issue, labels: [wanted] });
  }
};
