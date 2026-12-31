.libPaths(c("reference/rlib", .libPaths())); suppressMessages({library(muhaz); library(jsonlite)})
s <- fromJSON("src/test/resources/sets.json", simplifyDataFrame = FALSE)
for (k in c(5, 12, 13, 14, 16, 21)) { m <- muhaz(s[[k]]$t, s[[k]]$d); P <- m$pin$bw.pilot
  z <- which(m$msemin == 0 | m$bias.min == 0 | m$var.min == 0); cat("set", k - 1, "\n")
  for (i in z) cat("  i", i - 1, "bw", m$bw.loc[i] / P, "mse", m$msemin[i], "bias", m$bias.min[i], "var", m$var.min[i], " around", round(m$bw.loc[max(1, i - 2):min(51, i + 2)] / P, 3), " x/P", m$pin$min.grid[i] / P, " (R-x)/P", (m$pin$max.time - m$pin$min.grid[i]) / P, "\n") }
