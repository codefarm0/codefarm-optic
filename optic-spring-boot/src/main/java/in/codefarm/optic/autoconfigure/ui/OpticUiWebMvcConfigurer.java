package in.codefarm.optic.autoconfigure.ui;

import in.codefarm.optic.ui.web.OverviewController;
import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.web.method.HandlerTypePredicate;
import org.springframework.web.servlet.config.annotation.PathMatchConfigurer;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Mounts Optic's controllers under {@code optic.ui.path} and serves its assets from {@code classpath:/optic-static/}
 * (not through the host's {@code /static}), LLD §4.3 and §10.4.
 */
public final class OpticUiWebMvcConfigurer implements WebMvcConfigurer {

    private final String path;

    public OpticUiWebMvcConfigurer(String path) {
        this.path = path;
    }

    @Override
    public void configurePathMatch(PathMatchConfigurer configurer) {
        configurer.addPathPrefix(path, HandlerTypePredicate.forBasePackageClass(OverviewController.class));
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler(path + "/assets/**")
                .addResourceLocations("classpath:/optic-static/")
                .setCacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate());
    }
}
