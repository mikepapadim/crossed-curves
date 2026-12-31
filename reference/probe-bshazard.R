# Runs bshazard as a black box, and writes data and results for the comparison.
.libPaths(c("reference/rlib", .libPaths())); suppressMessages({library(bshazard); library(survival)})
print(args(bshazard))
tools::Rd2txt(utils:::.getHelpFile(help("bshazard")), options = list(underline_titles = FALSE))
set.seed(5); out <- list()
for (k in 1:12) { n <- c(60, 100, 300, 1000)[(k - 1) %% 4 + 1]; e <- rweibull(n, c(1, 1.5, .8)[(k - 1) %/% 4 + 1], 40); c <- rweibull(n, 3, 80); t <- pmin(e, c); d <- as.integer(e <= c)
  sink("/dev/null"); f <- bshazard(Surv(t, d) ~ 1, data = data.frame(t, d), verbose = FALSE); sink()
  if (k == 1) print(str(f))
  out[[k]] <- list(t = sprintf("%.17g", t), d = d, time = sprintf("%.17g", f$time), hazard = sprintf("%.17g", f$hazard), phi = f$phi, sv2 = f$sv2, df = f$df, n.event = f$raw.data$n.event, pt = sprintf("%.17g", f$raw.data$person.time)) }
writeLines(jsonlite::toJSON(out, digits = NA, auto_unbox = TRUE), "reference/build/bs.json")
