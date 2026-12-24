// SPDX-License-Identifier: MIT
package com.xpdustry.nucleus.update;

import com.xpdustry.nucleus.dependency.DependencyModule;
import com.xpdustry.nucleus.dependency.DependencyService;

public final class UpdateModule implements DependencyModule {

    @Override
    public void configure(final DependencyService.Binder binder) {
        binder.bind(SignatureVerifier.class);
        binder.bind(DistributionInfoProvider.class, DistributionInfoProviderImpl.class);
        binder.bind(UpdateService.class);
        binder.bind(UpdateCommand.class);
    }
}
