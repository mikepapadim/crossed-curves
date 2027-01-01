# Cox model, log-rank test, test of proportional hazards, and restricted means, by the package survival.
# Rscript reference/classic.R   (from the root of the repository)
library(survival)
set.seed(4)
rows <- list(); tables <- list()
for (i in 1:60) {
  n <- c(30, 120, 400)[i %% 3 + 1]
  arm <- rep(0:1, c(n, n + 7))
  k <- c(1, 1, 1.6)[i %% 3 + 1]
  t <- ifelse(arm == 0, rweibull(length(arm), 1, 30), rweibull(length(arm), k, 38)); lost <- runif(length(arm), 5, 90)
  d <- data.frame(set = i, time = round(pmin(t, lost), if (i %% 2) 0 else 3) + (i %% 2), event = as.integer(t <= lost), arm = arm) # every second set has many ties
  cox <- coxph(Surv(time, event) ~ arm, d); s <- summary(cox)$conf.int
  rank <- survdiff(Surv(time, event) ~ arm, d); zph <- cox.zph(cox)$table["arm", "p"]
  until <- min(tapply(d$time, d$arm, max))
  km <- summary(survfit(Surv(time, event) ~ arm, d), rmean = until)$table
  mean <- km[, grep("rmean$", colnames(km))]; se <- km[, grep("se\\(rmean\\)", colnames(km))]
  rows[[i]] <- data.frame(ratio = s[1], low = s[3], high = s[4], rank = pchisq(rank$chisq, 1, lower.tail = FALSE), zph = zph,
    mean0 = mean[1], mean1 = mean[2], se0 = se[1], se1 = se[2], median0 = km[1, "median"], median1 = km[2, "median"])
  tables[[i]] <- d
}
options(digits = 15)
write.csv(do.call(rbind, rows), "src/test/resources/classic/answers.csv", row.names = FALSE)
write.csv(do.call(rbind, tables), gzfile("src/test/resources/classic/trials.csv.gz"), row.names = FALSE, quote = FALSE)

# Hazards in steps with one ratio: Poisson regression
r <- do.call(rbind, lapply(tables[1:12], function(d) {
  cuts <- unname(quantile(d$time[d$event == 1], c(.25, .5, .75), type = 1))
  s <- survSplit(Surv(time, event) ~ arm, d, cut = cuts, episode = "step")
  g <- glm(event ~ factor(step) - 1 + arm + offset(log(time - tstart)), poisson, s, control = list(epsilon = 1e-13, maxit = 50))
  data.frame(t(cuts), t(exp(unname(coef(g)))))
}))
write.csv(r, "src/test/resources/classic/steps.csv", row.names = FALSE)
