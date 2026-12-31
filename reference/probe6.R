.libPaths(c("reference/rlib", .libPaths())); suppressMessages({library(muhaz); library(jsonlite)})
s <- fromJSON("src/test/resources/sets.json", simplifyDataFrame = FALSE); f17 <- function(x) sprintf("%.17g", x)
write_json(lapply(s, function(q) { m <- muhaz(q$t, q$d); list(n = sum(q$d), R = f17(m$pin$max.time), P = f17(m$pin$bw.pilot), S = f17(m$pin$bw.smooth), g = f17(m$pin$min.grid), b = f17(m$bw.loc)) }), "reference/build/grid.json", auto_unbox = TRUE)
