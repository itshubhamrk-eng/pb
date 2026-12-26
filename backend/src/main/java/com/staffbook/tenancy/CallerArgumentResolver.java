package com.staffbook.tenancy;

import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.MethodParameter;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;

/** Lets controllers declare a Caller parameter. */
@Component
class CallerArgumentResolver implements HandlerMethodArgumentResolver {
  /** Ahead of Spring's own resolvers: they claim every Principal and would look for a Caller where the Authentication is. */
  @Autowired
  void goFirst(RequestMappingHandlerAdapter adapter) {
    var resolvers = new ArrayList<HandlerMethodArgumentResolver>(List.of(this));
    resolvers.addAll(adapter.getArgumentResolvers());
    adapter.setArgumentResolvers(resolvers);
  }

  @Override
  public boolean supportsParameter(MethodParameter parameter) {
    return parameter.getParameterType() == Caller.class;
  }

  @Override
  public Caller resolveArgument(MethodParameter parameter, ModelAndViewContainer model, NativeWebRequest request,
      WebDataBinderFactory binder) {
    return Caller.current();
  }
}
