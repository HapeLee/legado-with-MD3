export const getPageTurnTarget = (start: number, viewportHeight: number, scrollEnd: number) => {
  const target = start + Math.max(1, viewportHeight - 100)
  return { target, waitingAt: Math.min(target, scrollEnd) }
}
