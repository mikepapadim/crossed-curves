# Installs the reference packages into reference/rlib. Run from the root of the repository.
lib <- "reference/rlib"
options(repos = "https://cloud.r-project.org", Ncpus = 8)
.libPaths(c(lib, .libPaths()))
want <- c("muhaz", "survsim", "bshazard", "flexsurv", "jsonlite")
install.packages(setdiff(want, rownames(installed.packages(lib))), lib = lib)
for (p in want) cat(p, if (requireNamespace(p, quietly = TRUE)) as.character(packageVersion(p)) else "MISSING", "\n")
