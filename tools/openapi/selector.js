/* global SwaggerUIBundle */
const selector = document.querySelector('#api');

function showContract() {
  // Cada especificación y su autorización viven en una instancia independiente.
  const node = document.createElement('div');
  document.querySelector('main').replaceChildren(node);
  SwaggerUIBundle({
    domNode: node,
    url: selector.value,
    validatorUrl: null,
    persistAuthorization: false,
    queryConfigEnabled: false,
    withCredentials: false,
    docExpansion: 'none',
    filter: true,
  });
}

selector.addEventListener('change', showContract);
showContract();
