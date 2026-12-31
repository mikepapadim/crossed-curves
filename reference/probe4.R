.libPaths(c("reference/rlib", .libPaths())); suppressMessages({library(muhaz); library(jsonlite)})
s <- fromJSON("src/test/resources/sets.json", simplifyDataFrame = FALSE)
write_json(lapply(s, function(q) { m <- muhaz(q$t, q$d); list(mse = m$msemin, bias = m$bias.min, var = m$var.min) }), "reference/build/mins.json", digits = NA)
