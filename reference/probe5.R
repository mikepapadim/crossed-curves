.libPaths(c("reference/rlib", .libPaths())); suppressMessages({library(muhaz); library(jsonlite)})
set.seed(5); out <- list(); f17 <- function(x) sprintf("%.17g", x)
for (k in 1:12) { n <- 200; t <- rweibull(n, 1, 40); d <- rbinom(n, 1, .8); b <- runif(1, 15, 30)
  m <- muhaz(t, d, bw.grid = c(b, b), bw.pilot = 6)
  out[[k]] <- list(t = f17(t), d = d, b = f17(b), P = 6, R = f17(m$pin$max.time), g = f17(m$pin$min.grid), bias = f17(m$bias.min)) }
write_json(out, "reference/build/probe5.json", auto_unbox = TRUE)
