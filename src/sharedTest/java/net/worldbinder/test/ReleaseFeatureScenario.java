package net.worldbinder.test;

import net.worldbinder.WorldBinder;

/** In-game checks of the 1.9.0 features. The two loaders execute the same steps. */
final class ReleaseFeatureScenario {
    private final FeatureDriver driver;
    private final RecordedDataChecks data;
    private final ReleaseFeatureUi ui;

    ReleaseFeatureScenario(FeatureDriver driver) {
        this.driver = driver;
        data = new RecordedDataChecks(driver);
        ui = new ReleaseFeatureUi(driver, data);
    }

    /** Needs an open singleplayer world and leaves it open. */
    void record() {
        data.recordFirst();
        data.recordSecond();
        ui.run();
    }

    /** Needs the title screen. Opens the exported world and leaves it again. Returns the number of checks. */
    int openExport() throws Exception {
        try (var export = driver.open(data.second)) {
            data.openedExport();
            ui.openedWorldIsProtected();
        }
        int checks = data.checks + ui.checks;
        WorldBinder.LOGGER.info("WORLDBINDER_RELEASE_FEATURES_PASS {} checks", checks);
        return checks;
    }
}
