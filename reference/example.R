# The simulated trial of the page and of from-r.R. The true hazard ratio is 0.7 at all times, and yet the smoothed hazards cross.
set.seed(11); n <- 220
draw <- function(scale) { e <- rweibull(n, 1.15, scale); c <- rweibull(n, 3, 45); data.frame(time = round(pmin(e, c), 2), event = as.integer(e <= c)) }
a <- draw(24); b <- draw(24 * 0.7^(-1 / 1.15)); r <- rbind(cbind(a, arm = "control"), cbind(b, arm = "treatment"))
write.csv(r, "examples/trial.csv", row.names = FALSE, quote = FALSE)
