// When the job page's "Does this job fit you?" card pins its resume footer to the bottom of the screen (app.js fitSide()).
// The card runs from its sticky top to FIT_CLEAR above the bottom (clear of the assistant button: its 56px + its 20px
// offset + 16px of air, the same 92px as styles.css). The footer is pinned only while the rules above it would still show
// at least FIT_RULES_MIN; on a shorter screen the card takes its natural height with the footer after the rules.
export const FIT_CLEAR = 92;
export const FIT_RULES_MIN = 260;
export const fitPinned = (viewH, top, footH) => viewH - top - FIT_CLEAR - footH >= FIT_RULES_MIN;
